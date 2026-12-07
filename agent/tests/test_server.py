"""Protocol v3 over real HTTPS (loopback): pairing, devices, revocation, abuse limits, error hygiene."""
import hashlib
import http.client
import os
import threading
import time
import unittest
from unittest import mock

import support  # noqa: F401
from support import TOKEN, LiveAgent, wait_for

from pocketwatch import app as agent
from pocketwatch import limits as agent_limits
from pocketwatch import pairing as ap
from pocketwatch.platform import windows as win
from pocketwatch import server as agent_server

NONCE = "q83vEjRWeJCrze8SNFZ4kA"
NONCE_BYTES = ap.decode_nonce(NONCE)
COMMIT = ap.commit_of(NONCE_BYTES)


class Flow(unittest.TestCase):
    """Base: a running agent whose approver (overridden per test class) stands in for the dialog."""
    expiry_s = 90.0
    reveal_s = ap.REVEAL_S

    def make_approver(self):
        return lambda *a: ap.APPROVE

    def setUp(self):
        self.gate = threading.Event()
        self.addCleanup(self.gate.set)
        self.live = LiveAgent(approver=self.make_approver(), expiry_s=self.expiry_s, reveal_s=self.reveal_s).start()
        self.addCleanup(self.live.stop)
        self.call = self.live.call

    def request(self, device="Pixel 8", commit=COMMIT):
        return self.call("POST", "/pair/request", {"device": device, "commit": commit}, token=None)

    def reveal(self, pair_id, nonce=NONCE):
        return self.call("POST", "/pair/reveal", {"id": pair_id, "nonce": nonce}, token=None)

    def begin(self, device="Pixel 8"):
        """request + reveal: the approval dialog is open now. Returns the request body."""
        status, body = self.request(device)
        self.assertEqual(status, 202)
        self.assertEqual(self.reveal(body["id"])[0], 200)
        return body

    def settle(self, pair_id, timeout=5.0):
        """Poll /pair/status until it is no longer pending; returns the final body."""
        end = time.time() + timeout
        while time.time() < end:
            status, body = self.call("GET", f"/pair/status?id={pair_id}", token=None)
            self.assertEqual(status, 200)
            if body["state"] != "pending":
                return body
            time.sleep(0.02)
        self.fail("still pending")

    def pair(self, device="Pixel 8"):
        body = self.begin(device)
        done = self.settle(body["id"])
        self.assertEqual(done["state"], "approved")
        return done["token"], done["device_id"]


class Hello(Flow):
    def test_hello_shape_and_fingerprint(self):
        status, body = self.call("GET", "/hello", token=None)
        self.assertEqual(status, 200)
        self.assertEqual({k: v for k, v in body.items() if k != "cert"},
                         {"v": 3, "name": "TEST-PC", "fp": agent.cert_fingerprint(), "paired": 0})
        self.assertEqual(len(body["fp"]), 64)

    def test_hello_certificate_matches_fingerprint(self):
        import base64
        import hashlib
        _, body = self.call("GET", "/hello", token=None)
        der = base64.urlsafe_b64decode(body["cert"] + "=" * (-len(body["cert"]) % 4))
        self.assertEqual(hashlib.sha256(der).hexdigest(), body["fp"])

    def test_hello_needs_no_token_but_is_private_only_and_rate_limited(self):
        self.live.services.open_limiter = agent_limits.RateLimiter(3, 60)
        self.assertEqual([self.call("GET", "/hello", token=None)[0] for _ in range(4)], [200, 200, 200, 429])
        self.live.services.open_limiter.reset()
        with mock.patch.object(agent_server, "allowed_client", lambda ip: False):
            for method, path in (("GET", "/hello"), ("POST", "/pair/request"), ("POST", "/pair/reveal"),
                                 ("GET", "/pair/status?id=x"),
                                 ("GET", "/devices"), ("POST", "/forget")):
                with self.assertRaises((OSError, http.client.HTTPException), msg=path):  # dropped at admission
                    self.call(method, path, b"{}" if method == "POST" else None)

    def test_hello_lists_the_tailnet_addresses_as_alt(self):
        self.live.services.alternates = lambda: ["100.101.102.103"]
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["alt"], ["100.101.102.103"])

    def test_hello_alt_is_validated_bounded_and_absent_when_empty(self):
        self.live.services.alternates = lambda: ["100.64.0.9", "8.8.8.8", "192.168.1.5", "100.128.0.1", "x",
                                                 "100.127.255.254", "100.64.0.9", "100.80.0.1", "fd7a:115c:a1e0::1"]
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["alt"], ["100.64.0.9", "100.80.0.1"])
        self.live.services.alternates = lambda: ["10.0.0.4"]
        self.assertNotIn("alt", self.call("GET", "/hello", token=None)[1])
        self.live.services.alternates = list
        self.assertNotIn("alt", self.call("GET", "/hello", token=None)[1])

    def test_wrong_methods_are_404(self):
        self.assertEqual(self.call("POST", "/hello", b"{}", token=None)[0], 404)
        self.assertEqual(self.call("GET", "/pair/request", token=None)[0], 404)
        self.assertEqual(self.call("POST", "/pair/status", b"{}", token=None)[0], 404)
        self.assertEqual(self.call("GET", "/pair/reveal", token=None)[0], 404)
        self.assertEqual(self.call("GET", "/forget")[0], 404)
        self.assertEqual(self.call("POST", "/devices", b"{}")[0], 404)


class Allowlist(unittest.TestCase):
    def test_tailscale_range_is_allowed_at_both_ends(self):
        for ip in ("100.64.0.1", "100.64.0.0", "100.127.255.254", "100.127.255.255", "100.100.100.100",
                   "::ffff:100.64.0.1"):
            self.assertTrue(agent_server.allowed_client(ip), ip)

    def test_just_outside_the_tailscale_range_is_refused(self):
        for ip in ("100.63.255.255", "100.128.0.0", "100.0.0.1", "101.64.0.1", "::ffff:100.128.0.0"):
            self.assertFalse(agent_server.allowed_client(ip), ip)

    def test_private_and_loopback_still_allowed_public_still_refused(self):
        for ip in ("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.83", "127.0.0.1", "169.254.1.1", "::1"):
            self.assertTrue(agent_server.allowed_client(ip), ip)
        for ip in ("8.8.8.8", "1.1.1.1", "172.32.0.1", "11.0.0.1", "2001:4860:4860::8888", "", "not-an-ip"):
            self.assertFalse(agent_server.allowed_client(ip), ip)

    def test_alternate_addresses_keeps_two_sorted_tailnet_ipv4(self):
        aa = agent_server.alternate_addresses
        self.assertEqual(aa(["192.168.1.83", "100.90.1.2", "127.0.0.1", "100.64.0.3", "100.70.0.1"]),
                         ["100.64.0.3", "100.70.0.1"])
        self.assertEqual(aa(["100.063.0.1", None, 7, "100.64.0.1 ", "100.128.0.1", "fd7a:115c:a1e0::5"]), [])
        self.assertEqual(aa([]), [])


class TailnetScan(unittest.TestCase):
    def test_scans_at_most_every_period_and_never_raises(self):
        now, calls = [0.0], []

        def scan():
            calls.append(1)
            if len(calls) == 3:
                raise OSError("no interfaces")
            return ["192.168.1.83", "100.101.1.2"]

        addrs = agent.TailnetAddresses(every_s=30, scan=scan, clock=lambda: now[0])
        self.assertEqual(addrs(), ["100.101.1.2"])
        now[0] = 10
        self.assertEqual((addrs(), len(calls)), (["100.101.1.2"], 1))
        now[0] = 31
        self.assertEqual((addrs(), len(calls)), (["100.101.1.2"], 2))
        now[0] = 70
        self.assertEqual(addrs(), [])


class Approved(Flow):
    def test_whole_flow(self):
        fp = self.call("GET", "/hello", token=None)[1]["fp"]
        status, body = self.request("Pixel 8")
        self.assertEqual(status, 202)
        self.assertEqual(set(body), {"id", "nl", "reveal_s", "expires_s"})
        self.assertGreaterEqual(len(body["id"]), 22)
        self.assertEqual(self.call("GET", f"/pair/status?id={body['id']}", token=None)[1], {"state": "pending"})
        status, shown = self.reveal(body["id"])
        self.assertEqual((status, set(shown)), (200, {"code"}))
        want = f"{int.from_bytes(hashlib.sha256(f'{fp}:{NONCE}:{body['nl']}'.encode()).digest()[:4], 'big') % 10000:04d}"
        self.assertEqual(shown["code"], want)  # what the phone computes on its own

        done = self.settle(body["id"])
        self.assertEqual(set(done), {"state", "token", "device_id"})
        token, device_id = done["token"], done["device_id"]
        self.assertGreaterEqual(len(token), 32)
        self.assertEqual(self.call("GET", f"/pair/status?id={body['id']}", token=None)[0], 404)  # exactly once
        self.assertEqual(self.live.paired, [1])  # the first-run QR stops appearing

        self.assertEqual(self.call("GET", "/stats", token=token)[0], 200)
        status, devices = self.call("GET", "/devices", token=token)
        self.assertEqual(status, 200)
        row = devices["devices"][0]
        self.assertEqual((row["id"], row["name"], row["current"]), (device_id, "Pixel 8", True))
        self.assertEqual(set(row), {"id", "name", "created", "last_seen", "current"})
        self.assertIsInstance(row["created"], int)
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["paired"], 1)
        self.assertNotIn(token, str(devices))
        self.assertNotIn(token, (self.live.home / "devices.json").read_text())

    def test_device_name_is_sanitised_before_anything_sees_it(self):
        _, device_id = self.pair("Ada's\nPixel <8>")
        self.assertEqual(self.call("GET", "/devices")[1]["devices"][0]["name"], "Adas Pixel 8")
        self.assertEqual(self.request(["not", "a", "string"])[0], 202)  # falls back to "Phone"

    def test_each_phone_gets_its_own_token(self):
        t1, d1 = self.pair("A")
        t2, d2 = self.pair("B")
        self.assertNotEqual((t1, d1), (t2, d2))
        names = [d["name"] for d in self.call("GET", "/devices", token=t2)[1]["devices"]]
        self.assertEqual(sorted(names), ["A", "B"])
        self.assertEqual([d["current"] for d in self.call("GET", "/devices", token=t2)[1]["devices"]
                          if d["id"] == d2], [True])

    def test_legacy_token_still_works_and_is_listed_as_legacy_phone(self):
        self.assertEqual(self.call("GET", "/stats", token=TOKEN)[0], 200)
        rows = self.call("GET", "/devices", token=TOKEN)[1]["devices"]
        self.assertEqual([(r["id"], r["name"], r["current"]) for r in rows], [("legacy", "Legacy phone", True)])
        token, _ = self.pair()
        rows = self.call("GET", "/devices", token=token)[1]["devices"]
        self.assertEqual(sorted((r["name"], r["current"]) for r in rows), [("Legacy phone", False), ("Pixel 8", True)])
        self.assertEqual(self.call("GET", "/stats", token=TOKEN)[0], 200)  # pairing did not touch it

    def test_approval_through_the_environment_switch_without_a_dialog(self):
        live = LiveAgent(approver=None).start()
        self.addCleanup(live.stop)
        with mock.patch.dict(os.environ, {"PW_APPROVE": "auto"}), \
                mock.patch.object(win, "windows_dialog", side_effect=AssertionError("a dialog must never open")):
            _, body = live.call("POST", "/pair/request", {"device": "Env", "commit": COMMIT}, token=None)
            live.call("POST", "/pair/reveal", {"id": body["id"], "nonce": NONCE}, token=None)
            end = time.time() + 5
            while time.time() < end:
                done = live.call("GET", f"/pair/status?id={body['id']}", token=None)[1]
                if done["state"] != "pending":
                    break
                time.sleep(0.02)
        self.assertEqual(done["state"], "approved")


class Denied(Flow):
    def make_approver(self):
        return lambda *a: ap.DENY

    def test_deny(self):
        body = self.begin()
        self.assertEqual(self.settle(body["id"]), {"state": "denied"})
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["paired"], 0)
        self.assertEqual(self.live.paired, [])
        self.assertNotIn("Pixel 8", str(self.call("GET", "/devices")[1]))

    def test_unknown_status_ids(self):
        for query in ("", "?id=", "?id=nope", "?id=" + "a" * 22, "?id=" + "a" * 500, "?id=../../x", "?x=1"):
            self.assertEqual(self.call("GET", "/pair/status" + query, token=None)[0], 404, query)

    def test_rate_limit_three_requests_per_five_minutes(self):
        codes = []
        for _ in range(4):
            status, body = self.request()
            codes.append(status)
            if status == 202:
                self.reveal(body["id"])
                self.settle(body["id"])
        self.assertEqual(codes, [202, 202, 202, 429])

    def test_bad_pair_bodies(self):
        for body in (b"", b"{", b"[]", b'{"device":"x"}', b'{"device":"x","commit":"short"}', b"\xff\xfe",
                     b'{"commit":5}', b"[" * 800, b'{"device":"x","nonce":"' + NONCE.encode() + b'"}'):
            self.live.pairing.limiter.reset()
            self.assertEqual(self.call("POST", "/pair/request", body, token=None), (400, {"error": "bad request"}), body)

    def test_oversized_pair_body_is_413(self):
        status, _ = self.call("POST", "/pair/request", b'{"device":"' + b"a" * 2000 + b'","commit":"' + COMMIT.encode() + b'"}',
                              token=None)
        self.assertEqual(status, 413)
        self.assertEqual(self.call("GET", "/hello", token=None)[0], 200)


class Busy(Flow):
    def make_approver(self):
        return lambda *a: self.gate.wait(5) and ap.APPROVE  # the person has not clicked yet

    def test_second_request_while_pending_is_409(self):
        first = self.begin("A")
        self.assertEqual(self.call("GET", f"/pair/status?id={first['id']}", token=None)[1], {"state": "pending"})
        status, second = self.request("B")
        self.assertEqual((status, second), (409, {"error": "busy, try again in a minute"}))
        self.gate.set()
        self.assertEqual(self.settle(first["id"])["state"], "approved")
        self.assertEqual(self.request("B")[0], 202)  # free again


class Expiry(Flow):
    expiry_s = 0.3

    def make_approver(self):
        return lambda *a: time.sleep(0.6) or ap.APPROVE  # answers too late

    def test_pending_then_expired_and_a_late_approval_is_ignored(self):
        body = self.begin()
        self.assertEqual(self.call("GET", f"/pair/status?id={body['id']}", token=None)[1], {"state": "pending"})
        self.assertTrue(wait_for(lambda: self.call("GET", f"/pair/status?id={body['id']}", token=None)[1]["state"] == "expired"))
        for t in [t for t in threading.enumerate() if t.name == "pair-dialog"]:
            t.join(5)
        self.assertEqual(self.call("GET", f"/pair/status?id={body['id']}", token=None)[1], {"state": "expired"})
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["paired"], 0)


class Reveal(Flow):
    """POST /pair/reveal over HTTPS: the dialog opens only after it, once, and only for the committed nonce."""

    def make_approver(self):
        self.opened = []
        return lambda name, code, timeout_s: self.opened.append(code) or self.gate.wait(5) and ap.DENY

    def test_no_dialog_before_the_reveal_and_one_after(self):
        _, body = self.request()
        time.sleep(0.2)
        self.assertEqual(self.opened, [])
        status, shown = self.reveal(body["id"])
        self.assertEqual(status, 200)
        self.assertTrue(wait_for(lambda: self.opened))
        self.assertEqual(self.reveal(body["id"]), (409, {"error": "already revealed"}))
        time.sleep(0.1)
        self.assertEqual(self.opened, [shown["code"]])

    def test_a_wrong_nonce_burns_the_request(self):
        _, body = self.request()
        self.assertEqual(self.reveal(body["id"], nonce="AAAAAAAAAAAAAAAAAAAAAA")[0], 403)
        self.assertEqual(self.reveal(body["id"])[0], 409)
        self.assertEqual(self.call("GET", f"/pair/status?id={body['id']}", token=None)[1], {"state": "denied"})
        time.sleep(0.1)
        self.assertEqual(self.opened, [])

    def test_unknown_and_bad_reveals(self):
        self.assertEqual(self.reveal("a" * 22)[0], 404)
        for body in (b"", b"{", b"[]", b'{"id":"' + b"a" * 22 + b'"}', b'{"nonce":"' + NONCE.encode() + b'"}',
                     b'{"id":"' + b"a" * 22 + b'","nonce":"short"}', b"\xff\xfe"):
            self.assertEqual(self.call("POST", "/pair/reveal", body, token=None), (400, {"error": "bad request"}), body)
        self.assertEqual(self.call("POST", "/pair/reveal", b'{"id":"' + b"a" * 2000 + b'"}', token=None)[0], 413)

    def test_reveals_share_the_open_rate_limit(self):
        self.live.services.open_limiter = agent_limits.RateLimiter(3, 60)
        self.assertEqual([self.reveal("a" * 22)[0] for _ in range(4)], [404, 404, 404, 429])


class RevealWindow(Flow):
    reveal_s = 0.3

    def test_an_unrevealed_request_expires_and_frees_the_slot(self):
        _, held = self.request("Rogue")
        self.assertEqual(self.request("Real")[0], 409)
        self.assertTrue(wait_for(lambda: self.call("GET", f"/pair/status?id={held['id']}", token=None)[1]["state"] == "expired"))
        self.assertEqual(self.reveal(held["id"])[0], 410)
        self.assertEqual(self.request("Real")[0], 202)


class Revocation(Flow):
    def test_revoked_token_is_401(self):
        token, device_id = self.pair()
        self.assertEqual(self.call("GET", "/stats", token=token)[0], 200)
        status, body = self.call("POST", "/forget", {"id": device_id}, token=TOKEN)  # another device revokes it
        self.assertEqual((status, body), (200, {"ok": True}))
        self.assertEqual(self.call("GET", "/stats", token=token)[0], 401)
        self.assertEqual(self.call("GET", "/hello", token=None)[1]["paired"], 1)  # only the legacy phone is left

    def test_forget_self(self):
        token, _ = self.pair()
        other, _ = self.pair("Other")
        self.assertEqual(self.call("POST", "/forget", {"id": "self"}, token=token), (200, {"ok": True}))
        self.assertEqual(self.call("GET", "/stats", token=token)[0], 401)
        self.assertEqual(self.call("GET", "/stats", token=other)[0], 200)  # only that phone was removed

    def test_forget_self_on_the_legacy_token_ends_it(self):
        self.assertEqual(self.call("GET", "/stats", token=TOKEN)[0], 200)
        self.assertEqual(self.call("POST", "/forget", {"id": "self"}, token=TOKEN), (200, {"ok": True}))
        self.assertEqual(self.call("GET", "/stats", token=TOKEN)[0], 401)
        self.assertFalse((self.live.home / "token").exists())  # no shared secret replaces it

    def test_forget_unknown_and_bad_bodies(self):
        self.assertEqual(self.call("POST", "/forget", {"id": "nope"})[0], 404)
        for body in (b"", b"{", b"[]", b'{"id":5}', b'{"id":""}', b'{"id":"' + b"a" * 41 + b'"}',
                     b'{"id":"self","x":1}', b'{"device":"x"}'):
            self.assertEqual(self.call("POST", "/forget", body)[0], 400, body)

    def test_cli_revoke_applies_to_the_running_server(self):
        token, device_id = self.pair()
        self.assertTrue(agent.device_store().revoke(device_id))  # what `agent.py --revoke` does
        self.assertEqual(self.call("GET", "/stats", token=token)[0], 401)


class Abuse(Flow):
    def test_authenticated_routes_need_a_token_and_share_the_lockout(self):
        for path in ("/devices", "/stats"):
            self.assertEqual(self.call("GET", path, token=None)[0], 401)
            self.assertEqual(self.call("GET", path, token="wrong")[0], 401)
        self.assertEqual(self.call("POST", "/forget", b'{"id":"self"}', token="wrong")[0], 401)
        for _ in range(agent_server.LOCKOUT_AFTER):
            self.call("GET", "/devices", token="wrong")
        self.assertEqual(self.call("GET", "/devices")[0], 429)  # even the right token is refused for a while
        self.assertEqual(self.call("GET", "/hello", token=None)[0], 200)  # a phone with a stale token can still re-pair

    def test_unauthenticated_routes_cannot_be_used_for_free_guessing(self):
        self.live.services.open_limiter = agent_limits.RateLimiter(5, 60)
        codes = [self.call("GET", "/pair/status?id=" + "a" * 22, token=None)[0] for _ in range(7)]
        self.assertEqual(codes, [404] * 5 + [429] * 2)

    def test_errors_never_carry_a_stack_trace_or_secret(self):
        def boom():
            raise RuntimeError(f"secret {TOKEN} at C:\\Users\\x\\agent.py line 42")
        self.live.services.snapshot = boom
        status, body = self.call("GET", "/stats")
        self.assertEqual((status, body), (500, {"error": "internal error"}))
        self.live.services.devices.is_full = boom
        status, body = self.request()
        self.assertEqual((status, body), (500, {"error": "internal error"}))

    def test_oversized_body_on_an_authenticated_route(self):
        self.assertEqual(self.call("POST", "/forget", b'{"id":"' + b"a" * 2000 + b'"}')[0], 413)
        self.assertEqual(self.call("GET", "/devices")[0], 200)


if __name__ == "__main__":
    unittest.main()
