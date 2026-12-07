"""The `pocketwatch` command line: subcommands, legacy flags, and a second start while one runs."""
import contextlib
import io
import os
import tempfile
import unittest
from unittest import mock

import support  # noqa: F401  (PW_APPROVE=deny, import path)

import pocketwatch
from pocketwatch import cli


def run(*argv):
    out, err = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = cli.main(list(argv))
    return code, out.getvalue(), err.getvalue()


class CliTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        env = mock.patch.dict(os.environ, {"PW_HOME": self.dir.name})
        env.start()
        self.addCleanup(env.stop)

    def test_the_background_agent_starts_in_its_own_folder(self):
        # Never in whatever folder setup ran from: Windows looks there first for nvidia-smi, claude and friends.
        from pocketwatch import home
        os.makedirs(self.dir.name, exist_ok=True)
        with mock.patch.object(home, "ensure_home"), mock.patch.object(cli.subprocess, "Popen") as popen:
            cli.spawn_detached(["pocketwatch", "start"])
        self.assertEqual(popen.call_args.kwargs["cwd"], self.dir.name)

    def test_the_current_folder_is_never_searched_for_programs(self):
        with mock.patch.dict(os.environ, {}, clear=False):
            os.environ.pop("NoDefaultCurrentDirectoryInExePath", None)
            run("version")
            self.assertEqual(os.environ.get("NoDefaultCurrentDirectoryInExePath"), "1")

    def test_version_prints(self):
        code, out, _ = run("version")
        self.assertEqual((code, out), (0, pocketwatch.__version__ + "\n"))

    def test_unknown_command_exits_2(self):
        code, _, _ = run("bogus")
        self.assertEqual(code, 2)

    def test_start_when_running(self):
        with mock.patch.object(cli, "already_running", return_value=True), \
                mock.patch.object(cli.app, "serve") as serve:
            code, out, _ = run("start")
        self.assertEqual(code, 0)
        self.assertIn("already running on port 8765", out)
        serve.assert_not_called()

    def test_legacy_flags_map(self):
        self.assertEqual(run("--devices"), run("devices"))
        self.assertIn("No paired devices", run("devices")[1])

    def test_status_when_stopped(self):
        with mock.patch.object(cli, "already_running", return_value=False):
            code, out, _ = run("status")
        self.assertEqual(code, 0)
        self.assertIn("not running", out)

    def test_already_running_false_on_closed_port(self):
        self.assertFalse(cli.already_running(1))  # nothing listens on port 1

    def test_approve_without_a_request(self):
        code, out, _ = run("approve", "--yes")
        self.assertEqual(code, 1)
        self.assertIn("No pairing request is waiting", out)

    def test_approve_yes_writes_the_decision(self):
        import json
        import time
        from pathlib import Path
        Path(self.dir.name, "approval.json").write_text(
            json.dumps({"name": "Pixel 8", "code": "4821", "nonce": "n0nce", "expires": time.time() + 60}))
        code, out, _ = run("approve", "--yes")
        self.assertEqual(code, 0)
        self.assertIn("4821", out)
        self.assertEqual(Path(self.dir.name, "decision").read_text(), "yes n0nce")

    def test_pair_never_replaces_the_certificate(self):
        from pocketwatch import app
        app.prepare()
        before = app.cert_fingerprint()
        with mock.patch.object(app, "lan_ip", return_value="10.9.8.7"), mock.patch.object(app, "show_pairing"):
            self.assertEqual(run("pair")[0], 0)
        self.assertEqual(app.cert_fingerprint(), before)


class SinglePort(unittest.TestCase):
    def test_second_server_cannot_bind_the_same_port(self):
        from http.server import BaseHTTPRequestHandler
        from pocketwatch import server
        first = server.Server(("127.0.0.1", 0), BaseHTTPRequestHandler)
        self.addCleanup(first.server_close)
        with self.assertRaises(OSError):
            second = server.Server(("127.0.0.1", first.server_address[1]), BaseHTTPRequestHandler)
            second.server_close()

    def test_losing_the_bind_race_to_our_own_agent_is_already_running(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {"PW_HOME": tmp}), \
                mock.patch.object(cli, "already_running", side_effect=[False, True]), \
                mock.patch.object(cli.app, "serve", side_effect=OSError("address in use")):
            code, out, _ = run("start")
        self.assertEqual(code, 0)
        self.assertIn("already running on port 8765", out)

    def test_port_held_by_another_program_is_an_error(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {"PW_HOME": tmp}), \
                mock.patch.object(cli, "already_running", return_value=False), \
                mock.patch.object(cli, "BIND_RETRY_S", 0.1), \
                mock.patch.object(cli.app, "serve", side_effect=OSError("address in use")):
            code, _, err = run("start")
        self.assertEqual(code, 1)
        self.assertIn("Another program", err)


if __name__ == "__main__":
    unittest.main()
