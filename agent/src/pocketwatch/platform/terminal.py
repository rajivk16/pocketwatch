"""Approve a phone from a terminal: the fallback on every OS when no dialog can be shown (SSH, headless).

The waiting agent writes `approval.json` (name, code, a random nonce, expiry) to the state folder, readable only by this user,
and polls for a `decision` file; `pocketwatch approve` shows the request and writes the decision. Both files
are removed when the request ends. No answer before the request expires is a timeout, never an approval.
"""
from __future__ import annotations

import json
import os
import secrets
import sys
import time

from pocketwatch import home
from pocketwatch.platform.base import APPROVE, DENY, TIMEOUT

PENDING_FILE, DECISION_FILE = "approval.json", "decision"


def _write(name: str, text: str):
    path = home.state_file(name)
    tmp = path.with_name(name + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    try:
        home.restrict(tmp)
    except OSError:
        pass
    os.replace(tmp, path)


def _clear():
    for name in (PENDING_FILE, DECISION_FILE, PENDING_FILE + ".tmp", DECISION_FILE + ".tmp"):
        home.state_file(name).unlink(missing_ok=True)


def pending() -> dict | None:
    """The waiting request ({"name", "code", "expires"}), or None when there is none or it has expired."""
    try:
        data = json.loads(home.state_file(PENDING_FILE).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or not isinstance(data.get("expires"), (int, float)) or data["expires"] < time.time():
        return None
    return data


def decide(allow: bool, nonce: str) -> bool:
    """Answer the request whose `nonce` the owner was shown. False when it is no longer the waiting one (it
    expired, or another request took its place), so an answer can never land on a request nobody saw."""
    req = pending()
    if req is None or not isinstance(req.get("nonce"), str) or req["nonce"] != nonce:
        return False
    _write(DECISION_FILE, f"{'yes' if allow else 'no'} {nonce}")
    return True


class TerminalApproval:
    def __init__(self, poll_s: float = 0.5, notify=None):
        self.poll_s, self.notify = poll_s, notify

    def __call__(self, name: str, code: str, timeout_s: float) -> str:
        home.ensure_home()
        _clear()
        deadline = time.time() + timeout_s
        nonce = secrets.token_urlsafe(16)
        _write(PENDING_FILE, json.dumps({"name": name, "code": code, "nonce": nonce, "expires": deadline}))
        print(f"Pairing request from '{name}' (the phone shows {code}). "
              "Approve it in a terminal with: pocketwatch approve", file=sys.stderr, flush=True)
        if self.notify:
            try:
                self.notify(name, code)
            except Exception:  # noqa: BLE001 - a notification is a courtesy
                pass
        try:
            while time.time() < deadline:
                try:
                    answer = home.state_file(DECISION_FILE).read_text(encoding="utf-8").strip()
                except OSError:
                    answer = ""
                if answer == f"yes {nonce}":
                    return APPROVE
                if answer == f"no {nonce}":
                    return DENY
                time.sleep(self.poll_s)
            return TIMEOUT
        finally:
            _clear()
