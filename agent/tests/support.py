"""Shared test fixture: the real handler over TLS on a loopback port, with all state in a temp PW_HOME.

Importing this module also makes sure no approval dialog can ever open (PW_APPROVE=deny).
"""
import http.client
import json
import os
import ssl
import sys
import tempfile
import threading
import time
from pathlib import Path
from unittest import mock

os.environ.setdefault("PW_APPROVE", "deny")
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "src"))

from pocketwatch import app as agent  # noqa: E402
from pocketwatch import home as agent_home  # noqa: E402
from pocketwatch import pairing as agent_pairing  # noqa: E402
from pocketwatch import server as agent_server  # noqa: E402
from pocketwatch import actions as aa  # noqa: E402

TOKEN = "unit-test-token-0123456789abcdef"
FAKE_STATS = {"cpu": 1.0, "ram": 2.0}


def wait_for(predicate, timeout=5.0):
    end = time.time() + timeout
    while time.time() < end:
        if predicate():
            return True
        time.sleep(0.02)
    return False


class LiveAgent:
    """Use as a context manager (or start()/stop()). `approver` and `expiry_s` go to the PairingManager."""

    def __init__(self, approver=None, expiry_s=90.0, snapshot=None, reveal_s=agent_pairing.REVEAL_S, history=None):
        self.history = history
        self.approver, self.expiry_s, self.snapshot = approver, expiry_s, snapshot or (lambda: dict(FAKE_STATS))
        self.reveal_s = reveal_s
        self.seen_from, self.paired = [], []

    def start(self):
        self.dir = tempfile.TemporaryDirectory()
        self.home = Path(self.dir.name)
        self.patches = [
            mock.patch.dict(os.environ, {"PW_HOME": str(self.home), "PW_ACTIONS": str(self.home / "actions.json")}),
            mock.patch.object(agent_home, "restrict", lambda p: None),
            mock.patch.object(agent, "restrict", lambda p: None),
        ]
        for p in self.patches:
            p.start()
        agent.make_certificate()
        self.store = agent.device_store(TOKEN)
        self.pairing = agent_pairing.PairingManager(agent.cert_fingerprint(), self.store, approver=self.approver,
                                                    on_paired=lambda: self.paired.append(1),
                                                    expiry_s=self.expiry_s, reveal_s=self.reveal_s)
        self.services = agent_server.Services(self.store, self.pairing, snapshot=self.snapshot,
                                              on_stats=self.seen_from.append, name="TEST-PC",
                                              fingerprint=agent.cert_fingerprint(),
                                              certificate=__import__("base64").urlsafe_b64encode(agent.cert_der()).decode().rstrip("="),
                                              history=self.history)
        aa.configure(TOKEN, lambda p: None)
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(agent.cert_path(), agent.key_path())
        self.server = agent_server.Server(("127.0.0.1", 0), agent_server.make_handler(self.services, ctx))
        self.port = self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, args=(0.02,), daemon=True).start()
        self.client_ctx = ssl.create_default_context(cafile=str(agent.cert_path()))
        return self

    def __enter__(self):
        return self.start()

    def __exit__(self, *exc):
        self.stop()

    def stop(self):
        self.server.shutdown()
        self.server.server_close()
        for p in reversed(self.patches):
            p.stop()
        self.dir.cleanup()

    def call(self, method, path, body=None, token=TOKEN, headers=None):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        conn = http.client.HTTPSConnection("127.0.0.1", self.port, context=self.client_ctx, timeout=10)
        h = dict(headers or {})
        if token:
            h["X-Token"] = token
        conn.request(method, path, body=body, headers=h)
        response = conn.getresponse()
        data = response.read()
        conn.close()
        return response.status, (json.loads(data) if data else None)
