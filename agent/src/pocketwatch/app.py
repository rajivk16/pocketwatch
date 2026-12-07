"""The Pocketwatch agent: the laptop's stats over HTTPS with a self-signed certificate the phone pins.

The command line lives in `cli.py` (`pocketwatch start`, `pair`, `devices`, ...); this module holds the
certificate, the pairing link and the server start.

Security model
  * TLS 1.2+ with a certificate generated on this machine; the phone pins its SHA-256 fingerprint (from the
    pairing QR or from mDNS), so no CA is trusted and nobody can impersonate the laptop.
  * Every paired phone has its own token (X-Token header, never in a URL), stored here only as a salted hash
    and compared in constant time. The shared pre-v3 token keeps working as the device "Legacy phone".
  * A new phone is paired with a 4-digit code shown on both screens and one click on Approve on this laptop;
    the code comes from a commit-then-reveal exchange, so a man in the middle has one 1-in-10^4 guess per
    (rate limited) attempt and still needs a human Yes.
  * Only private-network clients are served (RFC1918, link-local, Tailscale CGNAT); bad tokens lock an
    address out, unauthenticated routes are rate limited, slow clients are cut off.
  * State lives in ~/.pocketwatch/ (or $PW_HOME) with access limited to the current user.
"""
import atexit
import base64
import datetime
import hashlib
import ipaddress
import os
import signal
import socket
import ssl
import sys
import threading
import time
from urllib.parse import quote

import psutil

from pocketwatch import actions as actions
from pocketwatch import discovery as agent_discovery
from pocketwatch import home as agent_home
from pocketwatch import server as agent_server
from pocketwatch.devices import DeviceStore
from pocketwatch.home import restrict, state_file
from pocketwatch.history import History
from pocketwatch.metrics import Sampler
from pocketwatch.pairing import PairingManager


def cert_path():
    return state_file("cert.pem")


def key_path():
    return state_file("key.pem")


def paired_marker():
    return state_file("paired")


def device_store(override_token: str = "") -> DeviceStore:
    return DeviceStore(state_file("devices.json"), state_file("token"), override_token)


# ---------------------------------------------------------------- certificate
def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


class TailnetAddresses:
    """This laptop's Tailscale IPv4 addresses (interfaces in 100.64.0.0/10), for /hello "alt".

    Read from psutil at most every `every_s` seconds, so a burst of /hello calls costs one interface scan, and
    never raises: a failed scan gives no addresses."""

    def __init__(self, every_s: float = 30.0, scan=None, clock=time.monotonic):
        self.every_s, self.clock = every_s, clock
        self.scan = scan or (lambda: [a.address for addrs in psutil.net_if_addrs().values() for a in addrs
                                      if a.family == socket.AF_INET])
        self.lock = threading.Lock()
        self.at, self.value = None, []

    def __call__(self) -> list:
        with self.lock:
            now = self.clock()
            if self.at is None or now - self.at >= self.every_s:
                try:
                    self.value = agent_server.alternate_addresses(self.scan())
                except Exception:  # noqa: BLE001 - an interface scan must never break /hello
                    self.value = []
                self.at = now
            return list(self.value)


def make_certificate():
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import NameOID

    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "pocketwatch-agent")])
    now = datetime.datetime.now(datetime.timezone.utc)
    sans = [x509.DNSName(socket.gethostname()), x509.DNSName("localhost"),
            x509.IPAddress(ipaddress.ip_address("127.0.0.1"))]
    try:
        sans.append(x509.IPAddress(ipaddress.ip_address(lan_ip())))
    except ValueError:
        pass
    cert = (
        x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=3650))
        .add_extension(x509.SubjectAlternativeName(sans), critical=False)
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .sign(key, hashes.SHA256())
    )
    key_path().write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                             serialization.NoEncryption()))
    cert_path().write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    restrict(key_path())


def cert_der() -> bytes:
    return ssl.PEM_cert_to_DER_cert(cert_path().read_text())


def cert_fingerprint() -> str:
    return hashlib.sha256(cert_der()).hexdigest()


def cert_covers(host: str) -> bool:
    """True if the stored certificate names this address (so hostname checks on the phone succeed)."""
    from cryptography import x509
    cert = x509.load_pem_x509_certificate(cert_path().read_bytes())
    sans = cert.extensions.get_extension_for_class(x509.SubjectAlternativeName).value
    return ipaddress.ip_address(host) in sans.get_values_for_type(x509.IPAddress)


def prepare(rotate=False) -> DeviceStore:
    """Create the state folder and certificate on first run; --rotate starts over. No shared token is made: every
    phone gets its own through pairing. A `token` file left by an earlier install still works (as "Legacy phone")
    until it is revoked."""
    agent_home.ensure_home()
    if rotate:
        for name in ("cert.pem", "key.pem", "token", "devices.json", "paired"):
            state_file(name).unlink(missing_ok=True)
    if not (cert_path().exists() and key_path().exists()):
        make_certificate()
    return device_store()


# ---------------------------------------------------------------- pairing UI
def mark_paired():
    paired_marker().write_text(str(int(time.time())))


def note_phone_seen(ip: str):
    """The first authenticated reading from another machine means a phone has paired: stop nagging."""
    if paired_marker().exists():
        return
    mine = {a.address for addrs in psutil.net_if_addrs().values() for a in addrs}
    if ipaddress.ip_address(ip).is_loopback or ip in mine:  # a test from this very laptop is not a phone
        return
    mark_paired()


def pairing_link(host: str, port: int) -> str:
    """Where the laptop is and exactly which certificate it serves; no secret. The phone then pairs as it would
    after finding the laptop on the network: it shows a code, and this laptop asks its owner to approve it."""
    return (f"pocketwatch://pair?h={quote(host)}&p={port}"
            f"&f={cert_fingerprint()}&c={agent_discovery.b64url(cert_der())}&n={quote(socket.gethostname())}")


def show_pairing(host, port):
    import segno

    qr = segno.make(pairing_link(host, port), error="m")
    print("\nScan this with the phone camera. The phone shows a code; approve it here when this laptop asks:\n")
    qr.terminal(compact=True)
    png = state_file("pair.png")
    qr.save(str(png), scale=8, border=3, dark="#17130F", light="#F7F2EA")
    restrict(png)
    print(f"\n  Host {host}:{port}   fingerprint {cert_fingerprint()[:16]}...")
    print(f"  The same code is saved at {png} (it holds no secret)\n")


# ---------------------------------------------------------------- server
def serve(port: int, store: DeviceStore):
    try:  # run from the state folder: nothing is looked up or written relative to wherever it was started
        os.chdir(agent_home.home())
    except OSError:
        pass
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(cert_path(), key_path())
    actions.configure(store.legacy_token(), restrict)
    actions.ensure_actions_file()
    fingerprint = cert_fingerprint()
    pairing = PairingManager(fingerprint, store, on_paired=mark_paired)
    history = History(path=state_file("history.json"))
    history.load()
    atexit.register(history.save)
    try:  # systemd and launchd stop the agent with SIGTERM: exit normally so the history is saved
        signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    except (ValueError, OSError, AttributeError):
        pass
    sampler = Sampler(history=history)
    services = agent_server.Services(store, pairing, snapshot=sampler.snapshot, on_stats=note_phone_seen,
                                     name=socket.gethostname(), fingerprint=fingerprint,
                                     certificate=base64.urlsafe_b64encode(cert_der()).decode().rstrip("="),
                                     alternates=TailnetAddresses(), history=history)
    # Bind first: a second agent on the same port fails here, before mDNS or the sampler start.
    server = agent_server.Server(("0.0.0.0", port), agent_server.make_handler(services, ctx))
    agent_discovery.advertise(port, cert_der(), store.count, lan_ip)
    if not paired_marker().exists():  # first run: put the pairing code on screen, no command needed
        try:
            show_pairing(lan_ip(), port)
        except Exception:  # noqa: BLE001 - never let a cosmetic step stop the agent
            pass
    threading.Thread(target=sampler.run, daemon=True, name="sampler").start()
    time.sleep(1.2)  # let the first sample land before the first request
    server.serve_forever()


def stamp(epoch: int) -> str:
    return datetime.datetime.fromtimestamp(epoch).strftime("%Y-%m-%d %H:%M")


def print_devices(store: DeviceStore):
    rows = store.listing()
    if not rows:
        print("No paired devices.")
    for r in rows:
        print(f"{r['id']:<10} {r['name']:<30} created {stamp(r['created'])}   last seen {stamp(r['last_seen'])}")
