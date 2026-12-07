"""The public names of the open-source release (state folder, mDNS type, pairing link)."""
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401  (sets PW_APPROVE=deny and the import path)
from pocketwatch import app, discovery, home


class NamesTest(unittest.TestCase):
    def test_state_folder_default(self):
        with mock.patch.dict(os.environ, {"PW_HOME": ""}):
            self.assertEqual(home.home(), Path.home() / ".pocketwatch")

    def test_state_folder_override(self):
        with mock.patch.dict(os.environ, {"PW_HOME": "/tmp/x"}):
            self.assertEqual(home.home(), Path("/tmp/x"))

    def test_service_type(self):
        self.assertEqual(discovery.SERVICE_TYPE, "_pocketwatch._tcp.local.")

    def test_pair_link_scheme(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {"PW_HOME": tmp}):
            app.make_certificate()
            self.assertTrue(app.pairing_link("10.0.0.2", 8765).startswith("pocketwatch://pair?"))


if __name__ == "__main__":
    unittest.main()
