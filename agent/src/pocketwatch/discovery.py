"""Announce the agent on the local network (mDNS / DNS-SD `_pocketwatch._tcp.local.`).

TXT record: v=2, n=<name>, fp=<certificate sha256 hex>, p=<paired device count>, and the certificate itself
(DER, base64url) split into c0, c1, ... of at most 200 characters so the phone can pin it without a QR (it
must check sha256(DER) == fp). A certificate and its fingerprint are public by nature; no token is ever
published.
"""
import base64
import hashlib
import socket
import threading
from typing import Callable

SERVICE_TYPE = "_pocketwatch._tcp.local."
DEFAULT_PORT = 8765
CHUNK_CHARS = 200
NAME_MAX = 40
CHECK_EVERY_S = 5


def b64url(der: bytes) -> str:
    return base64.urlsafe_b64encode(der).decode().rstrip("=")


def cert_chunks(der: bytes) -> dict:
    text = b64url(der)
    return {f"c{i}": text[start:start + CHUNK_CHARS] for i, start in enumerate(range(0, len(text), CHUNK_CHARS))}


def cert_from_txt(props: dict) -> bytes:
    """What the phone does: join c0, c1, ... in order and decode."""
    parts, i = [], 0
    while f"c{i}" in props:
        parts.append(props[f"c{i}"])
        i += 1
    text = "".join(parts)
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def txt_properties(name: str, der: bytes, paired: int) -> dict:
    return {"v": "2", "n": name[:NAME_MAX], "fp": hashlib.sha256(der).hexdigest(), "p": str(paired),
            **cert_chunks(der)}


def txt_wire_size(props: dict) -> int:
    """Bytes of the TXT rdata: one length byte plus 'key=value' for every entry."""
    return sum(1 + len(f"{k}={v}".encode()) for k, v in props.items())


def advertise(port: int, der: bytes, paired_count: Callable[[], int], lan_ip: Callable[[], str]):
    """Register the service and keep it current: re-announce when the address or the paired count changes.

    Runs in a daemon thread; the returned event stops it (the agent never does, tests do)."""
    stop = threading.Event()
    try:
        from zeroconf import ServiceInfo, Zeroconf
    except ImportError:
        return stop

    host = socket.gethostname()
    instance = host if port == DEFAULT_PORT else f"{host}-{port}"  # agents on other ports must not clash

    def info(ip: str, paired: int, name: str = f"{instance}.{SERVICE_TYPE}"):
        return ServiceInfo(SERVICE_TYPE, name, addresses=[socket.inet_aton(ip)], port=port,
                           properties=txt_properties(host, der, paired), server=f"{host}.local.")

    def run():
        try:
            zc = Zeroconf()
            ip, paired = lan_ip(), paired_count()
            current = info(ip, paired)
            zc.register_service(current, allow_name_change=True)  # a second agent on one host gets "(2)"
        except Exception:  # noqa: BLE001 - no network or no multicast: the phone falls back to the QR
            return
        while not stop.wait(CHECK_EVERY_S):
            new_ip, new_paired = lan_ip(), paired_count()
            moved = new_ip != ip and new_ip != "127.0.0.1"  # the laptop moved networks
            if moved or new_paired != paired:
                ip, paired = (new_ip if moved else ip), new_paired
                try:
                    current = info(ip, paired, current.name)  # keep the name the network accepted
                    zc.update_service(current)
                except Exception:  # noqa: BLE001 - announcing is best effort
                    pass

    threading.Thread(target=run, daemon=True, name="mdns").start()
    return stop
