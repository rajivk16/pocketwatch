"""Device store: hashed per-device tokens, the legacy token, revocation, last_seen throttling."""
import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401

from pocketwatch import devices as ad
from pocketwatch import home as agent_home

LEGACY = "legacy-shared-token-abcdefghijklmnop"


class Store(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        patch = mock.patch.object(agent_home, "restrict", lambda p: None)
        patch.start()
        self.addCleanup(patch.stop)
        self.now = 1_700_000_000
        self.path = Path(self.dir.name) / "devices.json"
        self.token_path = Path(self.dir.name) / "token"
        self.store = self.make()

    def make(self, override=""):
        return ad.DeviceStore(self.path, self.token_path, override, clock=lambda: self.now)

    def test_digest_is_salted_sha256(self):
        # bash: printf '\x00\xffabc' | sha256sum
        self.assertEqual(ad.digest("00ff", "abc"), "24397706eb32f8691116fe4728d18eda7eacc40925e0ae26a5780cd8b8b13f80")
        self.assertNotEqual(ad.digest("00fe", "abc"), ad.digest("00ff", "abc"))

    def test_add_verify_and_nothing_secret_on_disk(self):
        token = "per-device-token-AAAAAAAAAAAAAAAAAAAA"
        device = self.store.add("Pixel 8", token)
        self.assertEqual(self.store.verify(token), device)
        self.assertIsNone(self.store.verify(token + "x"))
        self.assertIsNone(self.store.verify(""))
        self.assertIsNone(self.store.verify("x" * 500))
        raw = self.path.read_text()
        self.assertNotIn(token, raw)
        entry = json.loads(raw)["devices"][0]
        self.assertEqual(set(entry), {"id", "name", "created", "last_seen", "salt", "hash"})
        self.assertEqual(entry["hash"], ad.digest(entry["salt"], token))

    def test_ids_are_short_hex_so_the_cli_can_take_them(self):
        for n in range(30):
            self.assertRegex(self.store.add(f"d{n}", f"token-{n}" * 5), r"^[0-9a-f]{8}$")

    def test_each_device_has_its_own_salt_and_token(self):
        a, b = self.store.add("A", "token-a" * 5), self.store.add("B", "token-b" * 5)
        self.assertNotEqual(a, b)
        salts = {e["salt"] for e in json.loads(self.path.read_text())["devices"]}
        self.assertEqual(len(salts), 2)
        self.assertEqual((self.store.verify("token-a" * 5), self.store.verify("token-b" * 5)), (a, b))

    def test_revoke_removes_only_that_device(self):
        a, b = self.store.add("A", "token-a" * 5), self.store.add("B", "token-b" * 5)
        self.assertTrue(self.store.revoke(a))
        self.assertIsNone(self.store.verify("token-a" * 5))
        self.assertEqual(self.store.verify("token-b" * 5), b)
        self.assertFalse(self.store.revoke(a))
        self.assertFalse(self.store.revoke("nope"))

    def test_changes_from_another_process_apply_immediately(self):
        device = self.store.add("A", "token-a" * 5)
        self.make().revoke(device)  # what `agent.py --revoke` does
        self.assertIsNone(self.store.verify("token-a" * 5))

    def test_device_limit(self):
        with mock.patch.object(ad, "MAX_DEVICES", 2):
            self.store.add("A", "1" * 20)
            self.assertFalse(self.store.is_full())
            self.store.add("B", "2" * 20)
            self.assertTrue(self.store.is_full())
            with self.assertRaises(ad.DeviceLimitError):
                self.store.add("C", "3" * 20)

    def kept_token(self):
        """A shared token left by an earlier install (fresh installs never make one)."""
        self.token_path.write_text("kept-legacy-token-0123456789")
        return "kept-legacy-token-0123456789"

    def test_no_token_file_means_no_legacy_access(self):
        self.assertEqual(self.store.legacy_token(), "")
        self.assertIsNone(self.store.verify("anything-at-all-0123456789"))

    def test_a_kept_legacy_token_is_accepted(self):
        token = self.kept_token()
        self.assertEqual(self.store.verify(token), ad.LEGACY_ID)
        self.assertEqual(self.store.count(), 0)  # not listed until a phone actually uses it

    def test_override_token_acts_as_legacy(self):
        store = self.make(override=LEGACY)
        self.assertEqual(store.verify(LEGACY), ad.LEGACY_ID)

    def test_legacy_listed_after_first_use_and_revoke_ends_it(self):
        token = self.kept_token()
        self.store.touch(ad.LEGACY_ID)
        rows = self.store.listing(current=ad.LEGACY_ID)
        self.assertEqual([(r["id"], r["name"], r["current"]) for r in rows], [("legacy", "Legacy phone", True)])
        self.assertEqual(self.store.count(), 1)
        self.assertTrue(self.store.revoke(ad.LEGACY_ID))
        self.assertIsNone(self.store.verify(token))
        self.assertEqual(self.store.count(), 0)
        self.assertEqual(self.store.legacy_token(), "")  # no shared secret replaces it
        self.assertFalse(self.token_path.exists())
        self.assertFalse(self.store.revoke(ad.LEGACY_ID))  # nothing left to revoke until it is used again

    def test_revoking_legacy_beats_an_override_token(self):
        store = self.make(override=LEGACY)
        store.touch(ad.LEGACY_ID)
        store.revoke(ad.LEGACY_ID)
        self.assertIsNone(store.verify(LEGACY))

    def test_listing_never_exposes_hash_or_salt(self):
        self.store.add("Pixel 8", "t" * 30)
        row = self.store.listing(current="zzz")[0]
        self.assertEqual(set(row), {"id", "name", "created", "last_seen", "current"})
        self.assertFalse(row["current"])
        self.assertTrue(self.store.listing(current=row["id"])[0]["current"])

    def test_last_seen_written_at_most_once_a_minute(self):
        device = self.store.add("A", "token-a" * 5)
        clock = [1000.0]
        with mock.patch.object(ad.time, "monotonic", lambda: clock[0]):
            self.now += 5
            self.store.touch(device)
            first = self.store.listing()[0]["last_seen"]
            self.assertEqual(first, self.now)
            self.now += 30
            clock[0] += 30
            self.store.touch(device)
            self.assertEqual(self.store.listing()[0]["last_seen"], first)  # throttled
            self.now += 31
            clock[0] += 31
            self.store.touch(device)
            self.assertEqual(self.store.listing()[0]["last_seen"], self.now)

    def test_touch_of_a_revoked_device_does_not_bring_it_back(self):
        device = self.store.add("A", "token-a" * 5)
        self.store.revoke(device)
        self.store.touch(device)
        self.assertEqual(self.store.listing(), [])

    def test_corrupt_file_is_set_aside_and_treated_as_empty(self):
        self.path.write_text("{not json")
        self.assertIsNone(self.store.verify("anything" * 4))
        self.assertTrue(self.path.with_suffix(".bad").exists())
        self.assertEqual(self.store.listing(), [])
        self.store.add("A", "token-a" * 5)  # and the store works again

    def test_invalid_entries_are_skipped(self):
        good = {"id": "ok", "name": "N", "created": 1, "last_seen": 1, "salt": "00ff", "hash": "x"}
        bad = [{"id": 5}, {**good, "salt": "zz"}, {**good, "created": True}, "str", None]
        self.path.write_text(json.dumps({"devices": bad + [good]}))
        self.assertEqual([r["id"] for r in self.store.listing()], ["ok"])

    def test_file_is_restricted_to_the_user(self):
        calls = []
        with mock.patch.object(agent_home, "restrict", calls.append):
            self.store.add("A", "token-a" * 5)
        self.assertTrue(calls)  # the new file (and the token file when created) go through restrict()


if __name__ == "__main__":
    unittest.main()
