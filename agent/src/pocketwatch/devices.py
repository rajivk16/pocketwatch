"""Paired devices. Each phone has its own token; only a salted hash of it is stored on this laptop.

A shared token (the `token` file) left by an earlier install stays valid as the device "Legacy phone" (id
"legacy"), so a phone paired that way keeps working; new installs never create one. It is listed once it has been
used. Revoking it deletes the file: no shared secret replaces it.

State is re-read from disk on every call (the files are tiny), so `--devices` and `--revoke` run from another
process take effect on the running agent immediately.
"""
import hashlib
import hmac
import json
import os
import re
import secrets
import threading
import time
from pathlib import Path

from pocketwatch import home as agent_home

LEGACY_ID, LEGACY_NAME = "legacy", "Legacy phone"
MAX_DEVICES = 32
MAX_TOKEN_CHARS = 200     # longer values are never hashed (bounds work done for an unauthenticated caller)
TOUCH_INTERVAL_S = 60     # last_seen is written at most this often per device
ID_BYTES, SALT_BYTES = 4, 16


class DeviceLimitError(Exception):
    """Too many paired devices."""


def digest(salt: str, token: str) -> str:
    return hashlib.sha256(bytes.fromhex(salt) + token.encode()).hexdigest()


HEX = re.compile(r"^(?:[0-9a-f]{2})+$")


def _valid(entry) -> bool:
    return (isinstance(entry, dict) and all(isinstance(entry.get(k), str) for k in ("id", "name", "salt", "hash"))
            and HEX.match(entry["salt"]) is not None
            and all(isinstance(entry.get(k), int) and not isinstance(entry.get(k), bool)
                    for k in ("created", "last_seen")))


class DeviceStore:
    def __init__(self, devices_path: Path, token_path: Path, override_token: str = "", clock=time.time):
        self.path, self.token_path, self._override, self._clock = devices_path, token_path, override_token, clock
        self._lock = threading.RLock()
        self._touched = {}  # device id -> monotonic time of the last write

    # ------------------------------------------------------------ legacy token
    def legacy_token(self) -> str:
        if self._override:
            return self._override
        try:
            return self.token_path.read_text().strip()
        except OSError:
            return ""

    # ------------------------------------------------------------ file
    def _read(self):
        """(entries, legacy last_seen or None). A corrupt file is set aside, never silently overwritten."""
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            entries = [e for e in raw["devices"] if _valid(e)][:MAX_DEVICES]
            seen = raw.get("legacy_last_seen")
            return entries, seen if isinstance(seen, int) and not isinstance(seen, bool) else None
        except FileNotFoundError:
            return [], None
        except (OSError, ValueError, KeyError, TypeError, RecursionError):
            try:
                os.replace(self.path, self.path.with_suffix(".bad"))
            except OSError:
                pass
            return [], None

    def _write(self, entries, legacy_seen):
        body = json.dumps({"devices": entries, "legacy_last_seen": legacy_seen}, indent=2)
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(body, encoding="utf-8")
        agent_home.restrict(tmp)
        os.replace(tmp, self.path)

    # ------------------------------------------------------------ operations
    def verify(self, token: str):
        """The id of the device owning this token, or None. Compares against every device in constant time."""
        if not token or len(token) > MAX_TOKEN_CHARS:
            return None
        with self._lock:
            found = None
            for e in self._read()[0]:
                if hmac.compare_digest(digest(e["salt"], token), e["hash"]):
                    found = e["id"]
            legacy = self.legacy_token()
            if legacy and hmac.compare_digest(token.encode(), legacy.encode()):
                found = found or LEGACY_ID
            return found

    def add(self, name: str, token: str) -> str:
        """Register a device for an already-issued token; returns the device id. The token is not kept."""
        with self._lock:
            entries, legacy_seen = self._read()
            if len(entries) >= MAX_DEVICES:
                raise DeviceLimitError
            salt, now = secrets.token_hex(SALT_BYTES), int(self._clock())
            device_id = secrets.token_hex(ID_BYTES)  # hex: an id never starts with '-', so --revoke <id> parses
            while any(e["id"] == device_id for e in entries):
                device_id = secrets.token_hex(ID_BYTES)
            entries.append({"id": device_id, "name": name, "created": now, "last_seen": now,
                            "salt": salt, "hash": digest(salt, token)})
            self._write(entries, legacy_seen)
            return device_id

    def is_full(self) -> bool:
        return len(self._read()[0]) >= MAX_DEVICES

    def count(self) -> int:
        entries, legacy_seen = self._read()
        return len(entries) + (legacy_seen is not None)

    def listing(self, current=None) -> list:
        """Public view of every device (never the hash or salt)."""
        entries, legacy_seen = self._read()
        rows = [{"id": e["id"], "name": e["name"], "created": e["created"], "last_seen": e["last_seen"]}
                for e in entries]
        if legacy_seen is not None:
            try:
                created = int(self.token_path.stat().st_mtime)
            except OSError:
                created = legacy_seen
            rows.append({"id": LEGACY_ID, "name": LEGACY_NAME, "created": min(created, legacy_seen),
                         "last_seen": legacy_seen})
        for row in rows:
            row["current"] = row["id"] == current
        return rows

    def revoke(self, device_id: str) -> bool:
        with self._lock:
            entries, legacy_seen = self._read()
            if device_id == LEGACY_ID:
                if legacy_seen is None:
                    return False
                self._override = ""
                try:
                    self.token_path.unlink()
                except FileNotFoundError:
                    pass
                self._write(entries, None)
                return True
            kept = [e for e in entries if e["id"] != device_id]
            if len(kept) == len(entries):
                return False
            self._write(kept, legacy_seen)
            return True

    def touch(self, device_id: str):
        """Record that the device was just seen (at most once a minute per device; failures are ignored)."""
        now = time.monotonic()
        with self._lock:
            if now - self._touched.get(device_id, -TOUCH_INTERVAL_S) < TOUCH_INTERVAL_S:
                return
            self._touched[device_id] = now
            entries, legacy_seen = self._read()
            stamp = int(self._clock())
            if device_id == LEGACY_ID:
                legacy_seen = stamp
            else:
                device = next((e for e in entries if e["id"] == device_id), None)
                if device is None:
                    return
                device["last_seen"] = stamp
            try:
                self._write(entries, legacy_seen)
            except OSError:
                pass
