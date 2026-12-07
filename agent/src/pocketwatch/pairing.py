"""Pairing a phone: commit-then-reveal short authentication code, approval on this laptop, one-time token.

Flow (protocol v3):
1. The phone picks a secret 16-byte nonce n and posts its name and commit = sha256(n) (hex) to /pair/request.
2. This laptop stores the commit, picks its own random 16-byte n_L and answers 202 {id, nl}. No code exists
   yet and no dialog opens.
3. The phone posts {id, nonce: n} to /pair/reveal. The laptop checks sha256(n) == commit (constant time; one
   reveal per request, a wrong one burns it), computes code = sas_code(fp, n, n_L), opens the approval dialog
   with that code and answers {code}.
4. The phone computes the same code from the certificate it is actually connected to, the person compares the
   two screens and clicks Approve; the phone polls /pair/status and receives its new token exactly once.

Why the order matters: each side fixes its input before seeing the other's (the phone by the commit, the
laptop by sending n_L before the reveal), so a man in the middle cannot grind nonces until two different
certificates give the same code; every attempt is a fresh 1-in-10^4 guess that also needs a human Yes.
"""
import base64
import binascii
import hashlib
import hmac
import os
import re
import secrets
import threading
import time
from dataclasses import dataclass

from pocketwatch import devices as agent_devices
from pocketwatch.limits import RateLimiter
from pocketwatch.platform.base import APPROVE, DENY, DIALOG_TITLE, TIMEOUT, dialog_text  # noqa: F401

PENDING, APPROVED, DENIED, EXPIRED = "pending", "approved", "denied", "expired"
EXPIRY_S = 90.0                  # a whole request, from /pair/request to the click
REVEAL_S = 15.0                  # an unrevealed request frees the one pending slot this soon
RETAIN_S = 300.0                 # finished requests stay visible this long (the phone may poll late)
REQUESTS_PER_WINDOW, WINDOW_S = 3, 300.0
# Dialogs for the whole laptop, every address together: enough for an owner who retries a mismatched code, too few
# for a flood of requests from many addresses (each denied at once) to keep a dialog on the owner's screen.
DIALOGS_PER_WINDOW, DIALOG_WINDOW_S = 4, 600.0
ID_BYTES, TOKEN_BYTES, NONCE_BYTES = 16, 32, 16  # 16 bytes -> 22 url-safe characters
NONCE = re.compile(r"^[A-Za-z0-9_-]{22}(==)?$")  # 16 random bytes, base64url
COMMIT = re.compile(r"^[0-9a-f]{64}$")           # sha256(nonce bytes), lowercase hex
ID_SHAPE = re.compile(r"^[A-Za-z0-9_-]{22,64}$")
NAME_CHARS = re.compile(r"[^A-Za-z0-9 ._-]")
WHITESPACE = re.compile(r"\s")
NAME_MAX, DEFAULT_NAME = 30, "Phone"


# ---------------------------------------------------------------- pure helpers
def b64url(raw: bytes) -> str:
    """Base64url without padding: the one spelling both sides hash."""
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def decode_nonce(text) -> bytes | None:
    """The 16 bytes of a base64url nonce (padding optional), or None when it is not exactly that."""
    if not isinstance(text, str) or not NONCE.match(text):
        return None
    try:
        raw = base64.urlsafe_b64decode(text.rstrip("=") + "==")
    except (binascii.Error, ValueError):
        return None
    return raw if len(raw) == NONCE_BYTES else None


def commit_of(nonce: bytes) -> str:
    """The phone's commitment: sha256 of the raw nonce bytes, lowercase hex."""
    return hashlib.sha256(nonce).hexdigest()


def sas_code(fingerprint_hex: str, phone_nonce: bytes, laptop_nonce: bytes) -> str:
    """Four digits both sides compute: uint32_be(SHA256(fp_hex ":" b64url(n) ":" b64url(n_L))[0:4]) % 10000."""
    text = f"{fingerprint_hex.lower()}:{b64url(phone_nonce)}:{b64url(laptop_nonce)}"
    digest = hashlib.sha256(text.encode()).digest()
    return f"{int.from_bytes(digest[:4], 'big') % 10000:04d}"


def sanitise_device_name(raw) -> str:
    """ASCII letters, digits, space . _ - only, at most 30 characters; anything else is dropped.

    The name is shown in the approval dialog, so nothing that could break out of the quotes or add lines or
    look-alike letters may pass."""
    if not isinstance(raw, str):
        return DEFAULT_NAME
    name = " ".join(NAME_CHARS.sub("", WHITESPACE.sub(" ", raw)).split())[:NAME_MAX].strip()
    return name or DEFAULT_NAME


# ---------------------------------------------------------------- approval
def choose_approver():
    """PW_APPROVE=auto|deny skips the dialog entirely (tests and unattended runs); otherwise the OS's own way
    of asking (a dialog, or the terminal when there is no screen: see `pocketwatch.platform`)."""
    mode = os.environ.get("PW_APPROVE", "").lower()
    if mode in ("auto", "deny"):
        verdict = APPROVE if mode == "auto" else DENY
        return lambda name, code, timeout_s: verdict
    from pocketwatch import platform
    return platform.current().approver()


# ---------------------------------------------------------------- the pairing state machine
@dataclass
class Request:
    id: str
    name: str
    commit: str
    laptop_nonce: bytes
    created: float
    code: str = ""                   # set by a valid reveal, never before
    revealed: bool = False
    state: str = PENDING
    decided: float = 0.0
    token: str = ""
    ip: str = ""


class PairingManager:
    """At most one pending request at a time; every request expires; the dialog opens only after a valid
    reveal; the token leaves once."""

    def __init__(self, fingerprint: str, devices: agent_devices.DeviceStore, approver=None, on_paired=None,
                 expiry_s: float = EXPIRY_S, clock=time.monotonic, limiter=None, reveal_s: float = REVEAL_S):
        self.fingerprint, self.devices, self._approver, self._on_paired = fingerprint, devices, approver, on_paired
        self.expiry_s, self.reveal_s, self._clock = expiry_s, min(reveal_s, expiry_s), clock
        self.limiter = limiter or RateLimiter(REQUESTS_PER_WINDOW, WINDOW_S, clock)
        self.dialogs = RateLimiter(DIALOGS_PER_WINDOW, DIALOG_WINDOW_S, clock)
        self._requests = {}
        self._lock = threading.Lock()

    def request(self, ip: str, body):
        """POST /pair/request. body: the parsed JSON (or None). Returns (status, object)."""
        if not self.limiter.allow(ip):
            return 429, {"error": "too many requests"}
        if not isinstance(body, dict) or not isinstance(body.get("commit"), str) or not COMMIT.match(body["commit"]):
            return 400, {"error": "bad request"}
        name = sanitise_device_name(body.get("device"))
        with self._lock:
            self._purge()
            if any(r.state == PENDING for r in self._requests.values()):
                return 409, {"error": "busy, try again in a minute"}  # says nothing of what the owner is doing
            if self.devices.is_full():
                return 409, {"error": "too many paired devices"}
            req = Request(secrets.token_urlsafe(ID_BYTES), name, body["commit"], secrets.token_bytes(NONCE_BYTES),
                          self._clock(), ip=ip)
            self._requests[req.id] = req
        return 202, {"id": req.id, "nl": b64url(req.laptop_nonce), "reveal_s": int(self.reveal_s),
                     "expires_s": int(self.expiry_s)}

    def reveal(self, body):
        """POST /pair/reveal {id, nonce}. Only now is the code computed and the approval dialog opened.

        One reveal per request: a nonce that does not match the commit burns the request (no retry on the
        same id), a second reveal is refused, a late one finds the request expired."""
        if not isinstance(body, dict) or not isinstance(body.get("id"), str) or not ID_SHAPE.match(body["id"]):
            return 400, {"error": "bad request"}
        nonce = decode_nonce(body.get("nonce"))
        if nonce is None:
            return 400, {"error": "bad request"}
        with self._lock:
            self._purge()
            req = self._requests.get(body["id"])
            if req is None:
                return 404, {"error": "unknown request"}
            self._expire_if_due(req)
            if req.revealed:
                return 409, {"error": "already revealed"}
            if req.state != PENDING:
                return 410, {"error": "request is over"}
            req.revealed = True  # whatever happens next, this was the one reveal
            if not hmac.compare_digest(commit_of(nonce), req.commit):
                req.state, req.decided = DENIED, self._clock()
                return 403, {"error": "reveal does not match the commit"}
            if not self.dialogs.allow("laptop"):
                req.state, req.decided = DENIED, self._clock()
                return 429, {"error": "pairing is paused for a few minutes"}
            req.code = sas_code(self.fingerprint, nonce, req.laptop_nonce)
            left = max(0.0, self.expiry_s - (self._clock() - req.created))
        approver = self._approver or choose_approver()
        threading.Thread(target=self._decide, args=(req, approver, left), daemon=True, name="pair-dialog").start()
        return 200, {"code": req.code}

    def status(self, pair_id: str):
        """(status, object). An approved request hands over its token once and is then forgotten."""
        with self._lock:
            self._purge()
            req = self._requests.get(pair_id) if ID_SHAPE.match(pair_id or "") else None
            if req is None:
                return 404, {"error": "unknown request"}
            self._expire_if_due(req)
            if req.state != APPROVED:
                return 200, {"state": req.state}
            del self._requests[req.id]
            try:
                device_id = self.devices.add(req.name, req.token)
            except agent_devices.DeviceLimitError:
                return 200, {"state": DENIED}
            return 200, {"state": APPROVED, "token": req.token, "device_id": device_id}

    # ------------------------------------------------------------ internals
    def _decide(self, req: Request, approver, timeout_s: float):
        try:
            verdict = approver(f"{req.name} (from {req.ip})" if req.ip else req.name, req.code, timeout_s)
        except Exception:  # noqa: BLE001 - a broken dialog must never approve
            verdict = DENY
        with self._lock:
            self._expire_if_due(req)
            if req.state != PENDING:
                return
            req.decided = self._clock()
            if verdict == APPROVE:
                req.state, req.token = APPROVED, secrets.token_urlsafe(TOKEN_BYTES)
            else:
                req.state = EXPIRED if verdict == TIMEOUT else DENIED
        if req.state == APPROVED and self._on_paired:
            self._on_paired()

    def _expire_if_due(self, req: Request):
        age = self._clock() - req.created
        if req.state == PENDING and (age >= self.expiry_s or (not req.revealed and age >= self.reveal_s)):
            req.state, req.decided = EXPIRED, self._clock()

    def _purge(self):
        now = self._clock()
        for pair_id, req in list(self._requests.items()):
            self._expire_if_due(req)
            if req.state != PENDING and now - req.decided >= RETAIN_S:
                del self._requests[pair_id]
