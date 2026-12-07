"""The HTTPS server: routing, authentication and the abuse limits around every route.

Open routes (/hello, /pair/request, /pair/reveal, /pair/status) need no token but are rate limited per
address; every other route needs `X-Token` and shares the failed-token lockout. Only private-network clients are served, bodies are
capped at 1 KB, and a failure answers a short JSON error, never a stack trace.

Before any of that, a connection must be admitted: a private address with a free slot (MAX_CONNECTIONS in all,
PER_IP_CONNECTIONS per address), checked before a thread or a TLS handshake is spent on it. Each admitted
connection has CONN_DEADLINE_S in total, and request headers are capped (MAX_HEADERS lines of MAX_HEADER_LINE
bytes), so a slow or bloated client cannot hold the agent's threads or memory.
"""
import http.client
import ipaddress
import json
import os
import socket
import ssl
import threading
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Callable
from urllib.parse import parse_qs, urlparse

from pocketwatch import actions as actions
from pocketwatch.devices import DeviceStore
from pocketwatch.limits import Lockout, RateLimiter
from pocketwatch.pairing import PairingManager

IO_TIMEOUT_S = 5
CONN_DEADLINE_S = 10.0  # a whole request, handshake to reply
MAX_CONNECTIONS, PER_IP_CONNECTIONS = 32, 4
MAX_HEADERS, MAX_HEADER_LINE = 32, 8192
# The standard library reads request headers through http.client with these module limits (100 lines of 64 KB);
# this process only ever parses its own requests and the agent's own small replies, so tighter is safe.
http.client._MAXHEADERS = MAX_HEADERS
http.client._MAXLINE = MAX_HEADER_LINE
LINGER_S, LINGER_READS = 0.2, 8
LOCKOUT_AFTER, LOCKOUT_S = 5, 60
OPEN_REQUESTS_PER_MINUTE = 120  # every open route together, per address
PROTOCOL_VERSION = 3  # /hello "v": 3 = commit-then-reveal pairing (SPEC section 2)
OPEN_ROUTES = {("GET", "/hello"), ("POST", "/pair/request"), ("POST", "/pair/reveal"), ("GET", "/pair/status")}
AUTH_ROUTES = {("GET", "/stats"), ("GET", "/history"), ("GET", "/actions"), ("GET", "/run"), ("POST", "/run"), ("POST", "/cancel"),
               ("GET", "/devices"), ("POST", "/forget")}
BAD_REQUEST = (400, {"error": "bad request"})
CGNAT = ipaddress.ip_network("100.64.0.0/10")  # shared address space; Tailscale gives every device one
ALT_MAX = 2  # /hello "alt": at most this many alternate (Tailscale) addresses


def allowed_client(ip: str) -> bool:
    """Loopback, RFC1918, link-local and the Tailscale range (100.64.0.0/10) only; every public address is refused."""
    try:
        a = ipaddress.ip_address(ip)
    except ValueError:
        return False
    if a.version == 6 and a.ipv4_mapped:
        a = a.ipv4_mapped
    return a.is_loopback or a.is_private or a.is_link_local or a in CGNAT


def alternate_addresses(addresses) -> list:
    """The laptop's Tailscale IPv4 addresses among [addresses] (strings), sorted, de-duplicated, at most ALT_MAX.

    Anything that is not a dotted-quad IPv4 inside 100.64.0.0/10 is dropped, so /hello never carries more."""
    found = set()
    for text in addresses:
        try:
            a = ipaddress.IPv4Address(text)
        except (ValueError, TypeError):
            continue
        if a in CGNAT:
            found.add(a)
    return [str(a) for a in sorted(found)[:ALT_MAX]]


def json_object(raw: bytes):
    """The parsed body if it is a JSON object, else None."""
    try:
        value = json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError, RecursionError):
        return None
    return value if isinstance(value, dict) else None


@dataclass
class Services:
    """Everything a request needs, injected so tests can swap any part."""
    devices: DeviceStore
    pairing: PairingManager
    snapshot: Callable[[], dict]
    on_stats: Callable[[str], None]     # called with the client address of every served /stats
    name: str
    fingerprint: str
    certificate: str = ""   # the certificate DER, base64url without padding (public; lets a phone pair by address)
    alternates: Callable[[], list] = list  # this laptop's Tailscale addresses (/hello "alt"); cheap, cached by the caller
    lockout: Lockout = None
    open_limiter: RateLimiter = None
    history: object = None  # pocketwatch.history.History, or None when the agent keeps none

    def __post_init__(self):
        self.lockout = self.lockout or Lockout(LOCKOUT_AFTER, LOCKOUT_S)
        self.open_limiter = self.open_limiter or RateLimiter(OPEN_REQUESTS_PER_MINUTE, 60.0)


class Slots:
    """Connection slots: at most [total] at once and [per_ip] from one address. Thread-safe."""

    def __init__(self, total: int, per_ip: int):
        self.total, self.per_ip = total, per_ip
        self._lock = threading.Lock()
        self._by_ip = {}
        self._count = 0

    def take(self, ip: str) -> bool:
        with self._lock:
            if self._count >= self.total or self._by_ip.get(ip, 0) >= self.per_ip:
                return False
            self._count += 1
            self._by_ip[ip] = self._by_ip.get(ip, 0) + 1
            return True

    def give(self, ip: str):
        with self._lock:
            n = self._by_ip.get(ip, 0)
            if n <= 0:
                return
            self._count -= 1
            if n == 1:
                del self._by_ip[ip]
            else:
                self._by_ip[ip] = n - 1


def make_handler(svc: Services, ctx: ssl.SSLContext):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.0"  # one request per connection: nothing to keep alive or hold open
        timeout = IO_TIMEOUT_S
        server_version = "pocketwatch"
        sys_version = ""

        def setup(self):
            self.request.settimeout(IO_TIMEOUT_S)
            # wrap_socket takes over the raw socket's handle, so wrap first (no handshake yet) and let the deadline
            # act on the TLS socket: the whole request gets CONN_DEADLINE_S, since per-read timeouts alone let a
            # client trickle bytes forever.
            tls = ctx.wrap_socket(self.request, server_side=True, do_handshake_on_connect=False)
            self._deadline = threading.Timer(CONN_DEADLINE_S, _shut, args=(tls,))
            self._deadline.daemon = True
            self._deadline.start()
            try:
                tls.do_handshake()  # in the worker thread
            except BaseException:
                self._deadline.cancel()
                tls.close()
                raise
            self.request = tls
            super().setup()

        def send_error(self, code, message=None, explain=None):
            """Protocol errors (bad request line, 431 too many headers) answer the same short JSON as the rest."""
            try:
                self.close_connection = True
                self._send(code, {"error": "bad request"})
            except OSError:
                pass

        def finish(self):
            try:
                super().finish()
                self._linger()
            finally:
                self._deadline.cancel()
                self.request.close()  # the TLS socket made in setup(); the server only closes the original

        def _linger(self):
            """Let the client finish sending before closing: closing with unread request bytes makes the
            kernel reset the connection, and the reply (an error, usually) would be lost."""
            self.request.settimeout(LINGER_S)
            try:
                for _ in range(LINGER_READS):
                    if not self.request.recv(65536):
                        return
            except OSError:
                return

        def log_message(self, *a):
            pass

        def _send(self, code, obj):
            data = json.dumps(obj).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            self.wfile.write(data)

        def _slurp(self):
            """Read at most MAX_BODY bytes of a POST body (and drain a little more) so every reply, errors
            included, reaches the client instead of a reset. Returns (declared length or -1, bytes)."""
            if self.headers.get("Transfer-Encoding"):
                return -1, b""
            try:
                n = int(self.headers.get("Content-Length") or 0)
            except ValueError:
                return -1, b""
            if n < 0:
                return -1, b""
            try:
                raw = self.rfile.read(min(n, actions.MAX_BODY)) if n else b""
                if n > actions.MAX_BODY:
                    self.rfile.read(min(n - actions.MAX_BODY, 65536))
            except OSError:
                return -1, b""
            return n, raw

        def _gate(self, route, ip):
            """Address, route and abuse checks. Returns (ok, device id or None); replies itself when not ok."""
            if not allowed_client(ip):
                self._send(403, {})
            elif route not in OPEN_ROUTES | AUTH_ROUTES:
                self._send(404, {})
            elif route in OPEN_ROUTES:
                if svc.open_limiter.allow(ip):
                    return True, None
                self._send(429, {})
            elif svc.lockout.locked(ip):
                self._send(429, {})
            else:
                device = svc.devices.verify(self.headers.get("X-Token") or "")
                if device:
                    svc.devices.touch(device)
                    return True, device
                svc.lockout.fail(ip)
                self._send(401, {})
            return False, None

        def _handle(self, method):
            parsed = urlparse(self.path)
            route, ip = (method, parsed.path), self.client_address[0]
            n, body = self._slurp() if method == "POST" else (0, b"")  # read first: see _slurp
            ok, device = self._gate(route, ip)
            if not ok:
                return
            try:
                if n < 0:
                    code, obj = BAD_REQUEST
                elif n > actions.MAX_BODY:
                    code, obj = 413, {"error": "body too large"}
                else:
                    code, obj = self._dispatch(route, ip, device, body, parse_qs(parsed.query))
            except Exception:  # noqa: BLE001 - a bug must answer 500, not kill the worker or leak a trace
                code, obj = 500, {"error": "internal error"}
            self._send(code, obj)

        def _dispatch(self, route, ip, device, body, query):
            if route == ("GET", "/hello"):
                hello = {"v": PROTOCOL_VERSION, "name": svc.name, "fp": svc.fingerprint, "paired": svc.devices.count()}
                if svc.certificate:
                    hello["cert"] = svc.certificate
                alt = alternate_addresses(svc.alternates())
                if alt:
                    hello["alt"] = alt
                return 200, hello
            if route == ("POST", "/pair/request"):
                return svc.pairing.request(ip, json_object(body))
            if route == ("POST", "/pair/reveal"):
                return svc.pairing.reveal(json_object(body))
            if route == ("GET", "/pair/status"):
                return svc.pairing.status((query.get("id") or [""])[0])
            if route == ("GET", "/stats"):
                svc.on_stats(ip)
                return 200, svc.snapshot()
            if route == ("GET", "/history"):
                return self._history(query)
            if route == ("GET", "/actions"):
                return actions.get_actions()
            if route == ("GET", "/run"):
                return actions.get_run()
            if route == ("POST", "/run"):
                action = actions.parse_run_body(body)
                return BAD_REQUEST if action is None else actions.post_run(action)
            if route == ("POST", "/cancel"):
                return actions.post_cancel()
            if route == ("GET", "/devices"):
                return 200, {"devices": svc.devices.listing(current=device)}
            return self._forget(body, device)

        def _history(self, query):
            from pocketwatch.history import MAX_SERIES_PER_QUERY, SERIES, SPANS
            if svc.history is None:
                return 404, {"error": "no history"}
            names = [n for n in (query.get("series") or [""])[0].split(",") if n]
            span = (query.get("span") or ["3600"])[0]
            if (not 0 < len(names) <= MAX_SERIES_PER_QUERY or len(set(names)) != len(names)
                    or any(n not in SERIES for n in names) or not span.isdigit() or int(span) not in SPANS):
                return BAD_REQUEST
            return 200, svc.history.query(names, int(span))

        def _forget(self, body, device):
            parsed = json_object(body)
            target = parsed.get("id") if parsed is not None and set(parsed) == {"id"} else None
            if not isinstance(target, str) or not 0 < len(target) <= 40:
                return BAD_REQUEST
            if svc.devices.revoke(device if target == "self" else target):
                return 200, {"ok": True}
            return 404, {"error": "unknown device"}

        def do_GET(self):
            self._handle("GET")

        def do_POST(self):
            self._handle("POST")

    return Handler


def _shut(sock):
    try:
        sock.shutdown(socket.SHUT_RDWR)
    except OSError:
        pass


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 16

    def __init__(self, *a, **kw):
        self.slots = Slots(MAX_CONNECTIONS, PER_IP_CONNECTIONS)
        super().__init__(*a, **kw)

    def verify_request(self, request, client_address):
        """Admission, before a thread or a TLS handshake is spent: a private address with a free slot."""
        ip = client_address[0]
        if not allowed_client(ip):
            return False
        self.slots.per_ip = PER_IP_CONNECTIONS  # read at admission, so tests (and tuning) can change it live
        self.slots.total = MAX_CONNECTIONS
        return self.slots.take(ip)

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.give(client_address[0])

    def process_request(self, request, client_address):
        try:
            super().process_request(request, client_address)
        except Exception:  # noqa: BLE001 - no thread started: give the slot back here
            self.slots.give(client_address[0])
            raise
    # One agent per port. On Windows SO_REUSEADDR would let a second agent bind the same port silently;
    # SO_EXCLUSIVEADDRUSE makes the second bind fail instead.
    allow_reuse_address = os.name != "nt"

    def server_bind(self):
        if os.name == "nt" and hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        super().server_bind()

    def handle_error(self, request, client_address):  # scanners and aborted handshakes are routine
        pass
