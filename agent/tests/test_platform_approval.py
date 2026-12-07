"""Approving a phone on every OS: macOS dialog, zenity/kdialog, and the terminal fallback everywhere."""
import json
import os
import subprocess
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401

from pocketwatch.platform import base, linux, macos, terminal


def done(code=0, out=""):
    return subprocess.CompletedProcess([], code, out, "")


class Home(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        env = mock.patch.dict(os.environ, {"PW_HOME": self.dir.name})
        env.start()
        self.addCleanup(env.stop)
        self.home = Path(self.dir.name)


class MacDialog(Home):
    def approve(self, result):
        runner = mock.Mock(return_value=result) if not isinstance(result, Exception) else mock.Mock(side_effect=result)
        fallback = mock.Mock(return_value=base.DENY)
        verdict = macos.dialog_approver(run=runner, fallback=fallback)("Pixel 8", "4821", 90)
        return verdict, runner, fallback

    def test_macos_dialog_allow(self):
        self.assertEqual(self.approve(done(0, "Allow\n"))[0], base.APPROVE)

    def test_macos_dialog_deny(self):
        self.assertEqual(self.approve(done(0, "Deny\n"))[0], base.DENY)

    def test_macos_dialog_timeout(self):
        self.assertEqual(self.approve(done(0, "timeout\n"))[0], base.TIMEOUT)

    def test_macos_dialog_error_falls_back_to_terminal(self):
        verdict, _, fallback = self.approve(done(1, ""))
        self.assertEqual(verdict, base.DENY)
        fallback.assert_called_once()

    def test_dialog_text_is_an_argument_not_script_source(self):
        _, runner, _ = self.approve(done(0, "Allow\n"))
        args = runner.call_args[0][0]
        self.assertEqual(args[0], "osascript")
        script = args[args.index("-e") + 1]
        self.assertNotIn("Pixel 8", script)
        self.assertIn("Pixel 8", " ".join(args[args.index("-e") + 2:]))


class LinuxDialog(Home):
    def test_zenity_exit_codes(self):
        for code, verdict in ((0, base.APPROVE), (1, base.DENY), (5, base.TIMEOUT)):
            run = mock.Mock(return_value=done(code))
            got = linux.zenity_approver("/usr/bin/zenity", run=run, fallback=mock.Mock())("Pixel 8", "4821", 90)
            self.assertEqual(got, verdict)
            self.assertIn("--no-markup", run.call_args[0][0])

    def test_zenity_that_cannot_open_the_display_falls_back(self):
        run = mock.Mock(return_value=subprocess.CompletedProcess([], 1, "", "cannot open display: :0"))
        fallback = mock.Mock(return_value=base.APPROVE)
        got = linux.zenity_approver("/usr/bin/zenity", run=run, fallback=fallback)("Pixel 8", "4821", 90)
        self.assertEqual(got, base.APPROVE)
        fallback.assert_called_once()

    def test_fallback_gets_only_the_time_left(self):
        ticks = iter([0.0, 30.0])
        fallback = mock.Mock(return_value=base.TIMEOUT)
        linux.zenity_approver("/usr/bin/zenity", run=mock.Mock(side_effect=OSError("gone")), fallback=fallback,
                              clock=lambda: next(ticks))("Pixel 8", "4821", 90)
        self.assertEqual(fallback.call_args[0][2], 60)

    def test_macos_fallback_gets_only_the_time_left(self):
        ticks = iter([0.0, 85.0])
        fallback = mock.Mock(return_value=base.TIMEOUT)
        macos.dialog_approver(run=mock.Mock(return_value=done(1, "")), fallback=fallback,
                              clock=lambda: next(ticks))("Pixel 8", "4821", 90)
        self.assertEqual(fallback.call_args[0][2], 5)

    def test_xauthority_comes_from_the_session(self):
        self.assertIn("XAUTHORITY", linux.SESSION_VARS)

    def test_kdialog_timeout(self):
        run = mock.Mock(side_effect=subprocess.TimeoutExpired("kdialog", 90))
        got = linux.kdialog_approver("/usr/bin/kdialog", run=run, fallback=mock.Mock())("Pixel 8", "4821", 90)
        self.assertEqual(got, base.TIMEOUT)

    def test_linux_no_gui_uses_terminal(self):
        p = linux.LinuxPlatform(session_env=lambda: {})
        with mock.patch.dict(os.environ, {"DISPLAY": "", "WAYLAND_DISPLAY": ""}):
            self.assertFalse(p.gui_session())
            self.assertIsInstance(p.approver(), terminal.TerminalApproval)

    def test_linux_display_from_the_session_manager(self):
        p = linux.LinuxPlatform(session_env=lambda: {"WAYLAND_DISPLAY": "wayland-0"},
                                which=lambda name: "/usr/bin/zenity" if name == "zenity" else None)
        with mock.patch.dict(os.environ, {"DISPLAY": "", "WAYLAND_DISPLAY": ""}):
            self.assertTrue(p.gui_session())
            self.assertNotIsInstance(p.approver(), terminal.TerminalApproval)


class Terminal(Home):
    def test_terminal_approval_yes(self):
        approval = terminal.TerminalApproval(poll_s=0.02)

        def answer():
            end = time.time() + 3
            while not (self.home / "approval.json").exists() and time.time() < end:
                time.sleep(0.01)
            pending = json.loads((self.home / "approval.json").read_text())
            self.assertEqual((pending["name"], pending["code"]), ("Pixel 8", "4821"))
            terminal.decide(True, pending["nonce"])

        t = threading.Thread(target=answer)
        t.start()
        self.assertEqual(approval("Pixel 8", "4821", 3), base.APPROVE)
        t.join()
        self.assertFalse((self.home / "approval.json").exists())
        self.assertFalse((self.home / "decision").exists())

    def test_terminal_approval_times_out(self):
        self.assertEqual(terminal.TerminalApproval(poll_s=0.02)("Pixel 8", "4821", 0.3), base.TIMEOUT)
        self.assertEqual(list(self.home.iterdir()), [])

    def test_pending_is_none_without_a_request(self):
        self.assertIsNone(terminal.pending())

    def test_decide_without_a_request_is_refused(self):
        self.assertFalse(terminal.decide(True, "anything"))

    def test_decision_for_another_request_is_ignored(self):
        approval = terminal.TerminalApproval(poll_s=0.02)

        def answer_wrong():
            end = time.time() + 3
            while not (self.home / "approval.json").exists() and time.time() < end:
                time.sleep(0.01)
            (self.home / "decision").write_text("yes not-this-request")
        t = threading.Thread(target=answer_wrong)
        t.start()
        self.assertEqual(approval("Pixel 8", "4821", 0.5), base.TIMEOUT)
        t.join()

    def test_decide_refuses_when_the_request_changed(self):
        (self.home / "approval.json").write_text(json.dumps({"name": "B", "code": "1111", "nonce": "new",
                                                             "expires": time.time() + 60}))
        self.assertFalse(terminal.decide(True, "old"))
        self.assertFalse((self.home / "decision").exists())

    def test_pending_carries_a_random_nonce(self):
        approval = terminal.TerminalApproval(poll_s=0.02)
        seen = []

        def peek():
            end = time.time() + 3
            while not (self.home / "approval.json").exists() and time.time() < end:
                time.sleep(0.01)
            seen.append(terminal.pending()["nonce"])
        t = threading.Thread(target=peek)
        t.start()
        approval("Pixel 8", "4821", 0.3)
        t.join()
        self.assertGreaterEqual(len(seen[0]), 16)


if __name__ == "__main__":
    unittest.main()
