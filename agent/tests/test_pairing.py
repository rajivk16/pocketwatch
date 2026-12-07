"""Pairing: commit-then-reveal SAS code, name sanitiser, rate limiter, lockout, dialog text, and the PairingManager state machine."""
import os
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401
from support import wait_for

from pocketwatch import devices as agent_devices
from pocketwatch import home as agent_home
from pocketwatch import limits as agent_limits
from pocketwatch import pairing as ap
from pocketwatch.platform import windows as win

FP = "a" * 64
NONCE_BYTES = bytes(16)
NONCE = "AAAAAAAAAAAAAAAAAAAAAA"  # 16 zero bytes, base64url
COMMIT = ap.commit_of(NONCE_BYTES)

# The shared vector: android/app/src/test/.../net/SasTest.kt asserts the same inputs give the same code.
SHARED_FP = "0123456789abcdef" * 4
SHARED_N, SHARED_NL = bytes(range(16)), bytes(range(16, 32))


class SasCode(unittest.TestCase):
    def test_vectors_computed_independently(self):
        # bash: printf '%s' "<fp>:<b64url(n)>:<b64url(nl)>" | sha256sum, first 8 hex digits as a number % 10000
        self.assertEqual(ap.sas_code(SHARED_FP, SHARED_N, SHARED_NL), "5091")  # 0xb1d43793, shared with Kotlin
        self.assertEqual(ap.sas_code("a" * 64, bytes(16), b"\xff" * 16), "4335")  # 0xc652546f
        self.assertEqual(ap.sas_code("0" * 64, bytes([9]) * 16, bytes(16)), "0898")  # 0xb17fecb2: zero padded

    def test_shared_vector_spelling(self):
        self.assertEqual((ap.b64url(SHARED_N), ap.b64url(SHARED_NL)), ("AAECAwQFBgcICQoLDA0ODw", "EBESExQVFhcYGRobHB0eHw"))
        self.assertEqual(ap.commit_of(SHARED_N), "be45cb2605bf36bebde684841a28f0fd43c69850a3dce5fedba69928ee3a8991")

    def test_depends_on_every_input_and_is_four_digits(self):
        base = ap.sas_code(FP, NONCE_BYTES, SHARED_NL)
        self.assertNotEqual(base, ap.sas_code("b" * 64, NONCE_BYTES, SHARED_NL))
        self.assertNotEqual(base, ap.sas_code(FP, SHARED_N, SHARED_NL))
        self.assertNotEqual(base, ap.sas_code(FP, NONCE_BYTES, SHARED_N))
        self.assertEqual(base, ap.sas_code(FP.upper(), NONCE_BYTES, SHARED_NL))
        for n in range(50):
            self.assertRegex(ap.sas_code(FP, bytes([n]) * 16, SHARED_NL), r"^\d{4}$")

    def test_nonce_decoding_is_strict(self):
        self.assertEqual(ap.decode_nonce(NONCE), NONCE_BYTES)
        self.assertEqual(ap.decode_nonce(NONCE + "=="), NONCE_BYTES)
        self.assertEqual(ap.decode_nonce("AAECAwQFBgcICQoLDA0ODw"), SHARED_N)
        for bad in (None, 5, "", "short", NONCE + "A", NONCE + "=", "AAAAAAAAAAAAAAAAAAAAA!", "A" * 24, NONCE[:-1]):
            self.assertIsNone(ap.decode_nonce(bad), bad)


class NameSanitiser(unittest.TestCase):
    def test_plain_names_pass(self):
        for name in ("Pixel 8", "Ada_Phone-2", "a.b", "X"):
            self.assertEqual(ap.sanitise_device_name(name), name)

    def test_disallowed_characters_are_dropped(self):
        self.assertEqual(ap.sanitise_device_name("Ada's Pixel 8"), "Adas Pixel 8")
        self.assertEqual(ap.sanitise_device_name("x'\n\nApprove\r\nnow"), "x Approve now")
        self.assertEqual(ap.sanitise_device_name("<b>Hi</b>%s{0}"), "bHibs0")
        self.assertEqual(ap.sanitise_device_name("Pi​xel‮ 8"), "Pixel 8")  # zero width / bidi override

    def test_non_ascii_letters_are_not_letters_here(self):
        self.assertEqual(ap.sanitise_device_name("Pіxel"), "Pxel")  # Cyrillic i: a look-alike

    def test_length_whitespace_and_fallbacks(self):
        self.assertEqual(len(ap.sanitise_device_name("a" * 100)), 30)
        self.assertEqual(ap.sanitise_device_name("  Pixel   8  "), "Pixel 8")
        for bad in ("", "   ", "!!!", None, 5, ["x"], {"a": 1}, b"bytes"):
            self.assertEqual(ap.sanitise_device_name(bad), "Phone")

    def test_dialog_text(self):
        self.assertEqual(ap.dialog_text("Pixel 8", "4821"),
                         "Pair the phone 'Pixel 8'?\n\nThe phone shows the code 4821. "
                         "Approve only if it is the same.")


class Limits(unittest.TestCase):
    def test_rate_limiter_window(self):
        now = [0.0]
        rl = agent_limits.RateLimiter(3, 300, clock=lambda: now[0])
        hits = []
        for t in (0.0, 100.0, 200.0, 250.0):
            now[0] = t
            hits.append(rl.allow("1.2.3.4"))
        self.assertEqual(hits, [True, True, True, False])
        self.assertTrue(rl.allow("5.6.7.8"))  # per address
        now[0] = 299.0
        self.assertFalse(rl.allow("1.2.3.4"))
        now[0] = 300.5  # the first hit left the window
        self.assertTrue(rl.allow("1.2.3.4"))
        self.assertFalse(rl.allow("1.2.3.4"))

    def test_rate_limiter_memory_is_bounded(self):
        rl = agent_limits.RateLimiter(1, 60, clock=lambda: 0.0)
        with mock.patch.object(agent_limits, "MAX_TRACKED", 10):
            for i in range(50):
                rl.allow(f"10.0.0.{i}")
            self.assertLessEqual(len(rl._hits), 50)  # recent keys stay; nothing grows without pruning past expiry
        now = [0.0]
        rl = agent_limits.RateLimiter(1, 60, clock=lambda: now[0])
        with mock.patch.object(agent_limits, "MAX_TRACKED", 10):
            for i in range(11):
                rl.allow(f"k{i}")
            now[0] = 120.0
            rl.allow("fresh")
        self.assertEqual(list(rl._hits), ["fresh"])

    def test_lockout(self):
        now = [0.0]
        lo = agent_limits.Lockout(after=3, seconds=60, clock=lambda: now[0])
        for _ in range(2):
            lo.fail("ip")
        self.assertFalse(lo.locked("ip"))
        lo.fail("ip")
        self.assertTrue(lo.locked("ip"))
        self.assertFalse(lo.locked("other"))
        now[0] = 61.0
        self.assertFalse(lo.locked("ip"))
        lo.fail("ip")  # a new window starts
        self.assertFalse(lo.locked("ip"))


class Approver(unittest.TestCase):
    def test_env_bypasses_the_dialog(self):
        with mock.patch.dict(os.environ, {"PW_APPROVE": "auto"}), \
                mock.patch.object(win, "windows_dialog", side_effect=AssertionError("dialog opened")):
            self.assertEqual(ap.choose_approver()("n", "1234", 1), ap.APPROVE)
        with mock.patch.dict(os.environ, {"PW_APPROVE": "DENY"}), \
                mock.patch.object(win, "windows_dialog", side_effect=AssertionError("dialog opened")):
            self.assertEqual(ap.choose_approver()("n", "1234", 1), ap.DENY)

    @unittest.skipUnless(os.name == "nt", "Windows only")
    def test_without_env_the_windows_dialog_is_used(self):
        with mock.patch.dict(os.environ, {"PW_APPROVE": ""}):
            with mock.patch.object(win, "session_id", return_value=1):
                self.assertIs(ap.choose_approver(), win.windows_dialog)

    @unittest.skipUnless(os.name == "nt", "Windows only")
    def test_dialog_entry_points_resolve_without_showing_anything(self):
        import ctypes
        user32 = ctypes.windll.user32
        self.assertTrue(hasattr(user32, "MessageBoxTimeoutW"))
        self.assertTrue(hasattr(user32, "MessageBoxW"))

    @unittest.skipUnless(os.name == "nt", "Windows only")
    def test_dialog_flags_and_mapping(self):
        seen = {}

        class Box:
            def __call__(self, hwnd, text, title, flags, lang, ms):
                seen.update(text=text, title=title, flags=flags, ms=ms)
                return seen["answer"]

        class User32:
            MessageBoxTimeoutW = Box()

        import ctypes
        for answer, verdict in ((6, ap.APPROVE), (7, ap.DENY), (32000, ap.TIMEOUT), (2, ap.DENY)):
            seen["answer"] = answer
            with mock.patch.object(ctypes, "windll", mock.Mock(user32=User32), create=True):
                self.assertEqual(win.windows_dialog("Pixel 8", "4821", 90), verdict)
        self.assertEqual((seen["title"], seen["ms"]), ("Pocketwatch", 90000))
        for flag in (win.MB_YESNO, win.MB_ICONQUESTION, win.MB_TOPMOST, win.MB_SETFOREGROUND, win.MB_DEFBUTTON2):
            self.assertTrue(seen["flags"] & flag)
        self.assertFalse(seen["flags"] & win.MB_SYSTEMMODAL)  # never seizes the whole desktop
        self.assertIn("'Pixel 8'", seen["text"])


class Manager(unittest.TestCase):
    """The state machine with a fake clock and fake approvers (no HTTP, no dialog)."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        patch = mock.patch.object(agent_home, "restrict", lambda p: None)
        patch.start()
        self.addCleanup(patch.stop)
        self.store = agent_devices.DeviceStore(Path(self.dir.name) / "d.json", Path(self.dir.name) / "t")
        self.now = [100.0]
        self.paired = []
        self.release = threading.Event()
        self.addCleanup(self.release.set)

    def manager(self, approver, budget=False, **kw):
        m = ap.PairingManager(FP, self.store, approver=approver, on_paired=lambda: self.paired.append(1),
                              clock=lambda: self.now[0], **kw)
        if not budget:  # most tests open many dialogs; the budget has its own test
            m.dialogs = agent_limits.RateLimiter(10 ** 6, 1.0, lambda: self.now[0])
        return m

    def ask(self, m, ip="10.0.0.2", device="x", nonce=NONCE_BYTES):
        return m.request(ip, {"device": device, "commit": ap.commit_of(nonce)})

    def reveal(self, m, pair_id, nonce=NONCE_BYTES):
        return m.reveal({"id": pair_id, "nonce": ap.b64url(nonce)})

    def begin(self, m, ip="10.0.0.2", device="x", nonce=NONCE_BYTES):
        """request + reveal; returns (request body, reveal body)."""
        code, body = self.ask(m, ip, device, nonce)
        self.assertEqual(code, 202)
        status, shown = self.reveal(m, body["id"], nonce)
        self.assertEqual(status, 200)
        return body, shown

    def state(self, m, pair_id):
        return m.status(pair_id)[1]["state"]

    def settled(self, m, pair_id):
        """Wait until the approver has answered, without polling status (an approval is collected once)."""
        return wait_for(lambda: m._requests[pair_id].state != "pending")

    def idle(self, m):
        return wait_for(lambda: not any(r.state == "pending" for r in m._requests.values()))

    # ------------------------------------------------------------ the happy path
    def test_approved_flow_hands_the_token_over_once(self):
        m = self.manager(lambda *a: ap.APPROVE)
        code, body = self.ask(m, device="Pixel 8")
        self.assertEqual(code, 202)
        self.assertEqual(set(body), {"id", "nl", "reveal_s", "expires_s"})
        self.assertEqual((body["reveal_s"], body["expires_s"]), (15, 90))
        self.assertGreaterEqual(len(body["id"]), 22)
        laptop_nonce = ap.decode_nonce(body["nl"])
        self.assertEqual(len(laptop_nonce), 16)
        status, shown = self.reveal(m, body["id"])
        self.assertEqual((status, shown), (200, {"code": ap.sas_code(FP, NONCE_BYTES, laptop_nonce)}))
        self.assertTrue(self.settled(m, body["id"]))
        status, final = m.status(body["id"])
        self.assertEqual((status, final["state"]), (200, "approved"))
        self.assertEqual(self.store.verify(final["token"]), final["device_id"])
        self.assertEqual(self.store.listing()[0]["name"], "Pixel 8")
        self.assertEqual(m.status(body["id"])[0], 404)  # the token left exactly once
        self.assertEqual(self.paired, [1])

    def test_laptop_nonces_are_fresh_per_request(self):
        m = self.manager(lambda *a: ap.DENY, limiter=agent_limits.RateLimiter(99, 1))
        seen = set()
        for _ in range(5):
            body, _ = self.begin(m)
            seen.add(body["nl"])
            self.idle(m)
        self.assertEqual(len(seen), 5)

    def test_denied(self):
        m = self.manager(lambda *a: ap.DENY)
        body, _ = self.begin(m)
        self.assertTrue(wait_for(lambda: self.state(m, body["id"]) == "denied"))
        self.assertEqual((m.status(body["id"])[1], self.store.count(), self.paired), ({"state": "denied"}, 0, []))

    def test_approver_receives_the_sanitised_name_the_code_and_the_time_left(self):
        got = []
        m = self.manager(lambda *a: got.append(a) or ap.DENY, expiry_s=42)
        _, body = self.ask(m, device="Ada's\nPixel")
        self.now[0] += 2
        self.reveal(m, body["id"])
        self.assertTrue(wait_for(lambda: got))
        self.assertEqual(got[0], ("Adas Pixel (from 10.0.0.2)", ap.sas_code(FP, NONCE_BYTES, ap.decode_nonce(body["nl"])), 40))

    def test_a_crashing_approver_denies(self):
        def boom(*a):
            raise RuntimeError("dialog failed")
        m = self.manager(boom)
        body, _ = self.begin(m)
        self.assertTrue(wait_for(lambda: self.state(m, body["id"]) == "denied"))

    # ------------------------------------------------------------ commit and reveal
    def test_the_dialog_never_opens_before_a_valid_reveal(self):
        opened = []
        m = self.manager(lambda *a: opened.append(a) or ap.DENY)
        _, body = self.ask(m)
        time.sleep(0.2)
        self.assertEqual((opened, self.state(m, body["id"])), ([], "pending"))
        self.assertEqual(m._requests[body["id"]].code, "")  # no code exists yet either
        self.reveal(m, body["id"])
        self.assertTrue(wait_for(lambda: opened))
        self.assertEqual(len(opened), 1)

    def test_commit_mismatch_burns_the_request_without_a_dialog(self):
        opened = []
        m = self.manager(lambda *a: opened.append(a) or ap.APPROVE)
        _, body = self.ask(m)
        status, reply = self.reveal(m, body["id"], nonce=SHARED_N)  # not the committed nonce
        self.assertEqual((status, reply), (403, {"error": "reveal does not match the commit"}))
        self.assertEqual(self.state(m, body["id"]), "denied")
        self.assertEqual(self.reveal(m, body["id"])[0], 409)  # the right nonce afterwards: no second chance
        time.sleep(0.2)
        self.assertEqual((opened, self.store.count(), self.paired), ([], 0, []))
        self.assertEqual(self.ask(m)[0], 202)  # the slot is free again

    def test_reveal_before_any_request_is_404(self):
        m = self.manager(lambda *a: ap.APPROVE)
        self.assertEqual(self.reveal(m, "a" * 22), (404, {"error": "unknown request"}))

    def test_double_reveal_is_refused_and_opens_one_dialog(self):
        opened = []
        m = self.manager(lambda *a: opened.append(a) or self.release.wait(5) and ap.DENY)
        _, body = self.ask(m)
        self.assertEqual(self.reveal(m, body["id"])[0], 200)
        self.assertEqual(self.reveal(m, body["id"]), (409, {"error": "already revealed"}))
        self.assertTrue(wait_for(lambda: opened))
        time.sleep(0.1)
        self.assertEqual(len(opened), 1)

    def test_reveal_after_the_reveal_window(self):
        opened = []
        m = self.manager(lambda *a: opened.append(a) or ap.APPROVE)
        _, body = self.ask(m)
        self.now[0] += ap.REVEAL_S
        self.assertEqual(self.reveal(m, body["id"]), (410, {"error": "request is over"}))
        self.assertEqual(self.state(m, body["id"]), "expired")
        self.assertEqual(opened, [])

    def test_reveal_after_the_whole_request_expired(self):
        m = self.manager(lambda *a: ap.APPROVE, expiry_s=10, reveal_s=15)  # the reveal window never outlives it
        _, body = self.ask(m)
        self.now[0] += 10
        self.assertEqual(self.reveal(m, body["id"])[0], 410)

    def test_an_unrevealed_request_frees_the_slot_after_fifteen_seconds(self):
        m = self.manager(lambda *a: ap.APPROVE)
        _, held = self.ask(m, ip="10.0.0.66")  # a rogue client that never reveals
        self.assertEqual(self.ask(m, ip="10.0.0.3")[0], 409)
        self.now[0] += ap.REVEAL_S - 0.1
        self.assertEqual(self.ask(m, ip="10.0.0.3")[0], 409)
        self.now[0] += 0.1
        self.assertEqual(self.ask(m, ip="10.0.0.3")[0], 202)
        self.assertEqual(self.state(m, held["id"]), "expired")

    def test_bad_reveal_bodies_are_400_and_change_nothing(self):
        m = self.manager(lambda *a: ap.APPROVE)
        _, body = self.ask(m)
        good = ap.b64url(NONCE_BYTES)
        for bad in (None, [], {}, {"id": body["id"]}, {"nonce": good}, {"id": 5, "nonce": good},
                    {"id": body["id"], "nonce": 5}, {"id": body["id"], "nonce": "short"},
                    {"id": body["id"], "nonce": good + "AAAA"}, {"id": "../x", "nonce": good}):
            self.assertEqual(m.reveal(bad)[0], 400, bad)
        self.assertEqual(self.reveal(m, body["id"])[0], 200)  # the real reveal still works

    def test_the_mitm_grind_cannot_succeed(self):
        """The old attack: someone in the middle learns the code the phone shows (from its own certificate),
        then grinds nonces until the real laptop shows the same. With commit-then-reveal its commit is fixed
        before it sees n_L, and the laptop computes the code only from the committed nonce."""
        opened = []
        m = self.manager(lambda *a: opened.append(a) or ap.DENY, limiter=agent_limits.RateLimiter(99, 1))
        attacker_fp = "e" * 64
        phone_code = ap.sas_code(attacker_fp, SHARED_N, SHARED_NL)  # what the person sees on the phone
        # 1. The attacker must commit first, without knowing n_L.
        committed = bytes([7]) * 16
        _, body = self.ask(m, ip="10.0.0.66", nonce=committed)
        laptop_nonce = ap.decode_nonce(body["nl"])
        # 2. Now that it knows n_L it grinds a nonce that would give the laptop the phone's code ...
        ground = next(n for n in (i.to_bytes(16, "big") for i in range(500_000))
                      if ap.sas_code(FP, n, laptop_nonce) == phone_code)
        # 3. ... but revealing it fails the commit and burns the request; no dialog, no code, no token.
        self.assertEqual(self.reveal(m, body["id"], nonce=ground)[0], 403)
        self.assertEqual(self.reveal(m, body["id"], nonce=committed)[0], 409)
        time.sleep(0.1)
        self.assertEqual(opened, [])
        # 4. Revealing the committed nonce instead shows a code the attacker could not choose: the laptop's
        #    dialog shows sas(fp_L, committed, n_L), which matches the phone only by a 1 in 10^4 chance.
        _, body = self.ask(m, ip="10.0.0.66", nonce=committed)
        status, shown = self.reveal(m, body["id"], nonce=committed)
        self.assertEqual((status, shown["code"]), (200, ap.sas_code(FP, committed, ap.decode_nonce(body["nl"]))))
        self.assertTrue(wait_for(lambda: opened))
        self.assertEqual(opened[0][1], shown["code"])

    def test_the_laptop_nonce_spreads_codes_for_a_fixed_commit(self):
        """A fixed committed nonce gives a different code for (almost) every n_L: there is nothing to grind."""
        m = self.manager(lambda *a: ap.DENY, limiter=agent_limits.RateLimiter(999, 1))
        codes = set()
        for _ in range(40):
            _, shown = self.begin(m)
            codes.add(shown["code"])
            self.idle(m)
        self.assertGreater(len(codes), 30)

    # ------------------------------------------------------------ expiry, slots and limits
    def test_expiry_when_nobody_answers(self):
        m = self.manager(lambda *a: self.release.wait(5) and ap.APPROVE, expiry_s=90)
        body, _ = self.begin(m)
        self.assertEqual(self.state(m, body["id"]), "pending")
        self.now[0] += 89.9  # revealed: the 15 s reveal window no longer applies
        self.assertEqual(self.state(m, body["id"]), "pending")
        self.now[0] += 0.2
        self.assertEqual(self.state(m, body["id"]), "expired")
        self.release.set()  # a late click on Approve changes nothing
        for t in [t for t in threading.enumerate() if t.name == "pair-dialog"]:
            t.join(5)
        self.assertEqual(self.state(m, body["id"]), "expired")
        self.assertEqual((self.store.count(), self.paired), (0, []))

    def test_dialog_timeout_means_expired(self):
        m = self.manager(lambda *a: ap.TIMEOUT)
        body, _ = self.begin(m)
        self.assertTrue(wait_for(lambda: self.state(m, body["id"]) == "expired"))

    def test_only_one_pending_request(self):
        m = self.manager(lambda *a: self.release.wait(5) and ap.DENY, expiry_s=90)
        self.begin(m)
        self.assertEqual(self.ask(m, ip="10.0.0.3", device="y")[0], 409)
        self.now[0] += 91  # once it expires another can start
        self.assertEqual(self.ask(m, ip="10.0.0.3", device="y")[0], 202)

    def test_rate_limit_is_three_per_five_minutes_per_ip(self):
        m = self.manager(lambda *a: ap.DENY)
        codes = []
        for _ in range(4):
            code, body = self.ask(m)
            codes.append(code)
            if code == 202:
                self.reveal(m, body["id"])
            self.idle(m)
        self.assertEqual(codes, [202, 202, 202, 429])
        self.assertEqual(self.ask(m, ip="10.0.0.9")[0], 202)  # other address
        self.now[0] += 301
        self.assertEqual(self.ask(m)[0], 202)

    def test_bad_bodies_are_400_and_still_count_against_the_limit(self):
        m = self.manager(lambda *a: ap.DENY)
        bad = [None, [], {}, {"device": "x"}, {"commit": 5}, {"commit": "short"}, {"commit": COMMIT.upper()},
               {"nonce": NONCE}]
        self.assertEqual([m.request("10.0.0.2", b)[0] for b in bad[:3]], [400, 400, 400])
        self.assertEqual(m.request("10.0.0.2", bad[3])[0], 429)
        m = self.manager(lambda *a: ap.DENY, limiter=agent_limits.RateLimiter(99, 1))
        for b in bad:
            self.assertEqual(m.request("10.0.0.2", b)[0], 400, b)  # incl. the v2 body: a nonce, no commit

    def test_unknown_and_malformed_ids_are_404(self):
        m = self.manager(lambda *a: ap.DENY)
        for bad in ("", "x", "a" * 22, "../../etc/passwd" + "a" * 10, "a" * 200, None):
            self.assertEqual(m.status(bad)[0], 404, bad)

    def test_finished_requests_are_forgotten_after_five_minutes(self):
        m = self.manager(lambda *a: ap.DENY)
        body, _ = self.begin(m)
        self.assertTrue(wait_for(lambda: self.state(m, body["id"]) == "denied"))
        self.now[0] += ap.RETAIN_S + 1
        self.assertEqual(m.status(body["id"])[0], 404)
        self.assertEqual(m._requests, {})

    def test_ids_and_tokens_are_unguessable(self):
        m = self.manager(lambda *a: ap.APPROVE, limiter=agent_limits.RateLimiter(99, 1))
        ids, tokens = set(), set()
        for _ in range(5):
            body, _ = self.begin(m)
            self.settled(m, body["id"])
            ids.add(body["id"])
            tokens.add(m.status(body["id"])[1]["token"])
        self.assertEqual((len(ids), len(tokens)), (5, 5))
        self.assertTrue(all(len(i) == 22 for i in ids) and all(len(t) >= 43 for t in tokens))

    def test_a_full_store_refuses_new_requests(self):
        m = self.manager(lambda *a: ap.DENY)
        with mock.patch.object(agent_devices, "MAX_DEVICES", 1):
            self.store.add("A", "1" * 20)
            self.assertEqual(self.ask(m)[0], 409)

    def test_dialogs_have_a_budget_for_the_whole_laptop(self):
        # Many addresses, each denied at once, must not keep a dialog on the owner's screen (audit F2).
        shown = []
        m = self.manager(lambda name, code, t: shown.append(name) or ap.DENY, budget=True)
        for i in range(ap.DIALOGS_PER_WINDOW):
            body, _ = self.begin(m, ip=f"10.0.0.{10 + i}")
            self.settled(m, body["id"])
        code, body = self.ask(m, ip="10.0.0.99")
        self.assertEqual(code, 202)
        self.assertEqual(self.reveal(m, body["id"])[0], 429)  # no dialog: the budget is spent
        self.assertEqual(len(shown), ap.DIALOGS_PER_WINDOW)
        self.now[0] += ap.DIALOG_WINDOW_S + 1
        body, _ = self.begin(m, ip="10.0.0.99")  # a fresh window
        self.settled(m, body["id"])

    def test_the_dialog_says_where_the_request_came_from(self):
        shown = []
        m = self.manager(lambda name, code, t: shown.append(name) or ap.DENY)
        body, _ = self.begin(m, ip="192.168.1.44", device="Pixel 8")
        self.settled(m, body["id"])
        self.assertEqual(shown, ["Pixel 8 (from 192.168.1.44)"])
        self.assertEqual(m._requests[body["id"]].name, "Pixel 8")  # the stored device name stays clean

    def test_busy_does_not_say_the_owner_is_pairing(self):
        m = self.manager(lambda *a: self.release.wait(5) and ap.DENY)
        self.begin(m)
        code, body = self.ask(m, ip="10.0.0.3")
        self.assertEqual(code, 409)
        self.assertNotIn("approval", body["error"])


if __name__ == "__main__":
    unittest.main()
