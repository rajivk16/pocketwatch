"""Starting at login on every OS: written entries quote paths with spaces, install twice is a no-op, removing
nothing is fine. Nothing here touches the real machine: each writer gets a temp home and a fake runner."""
import plistlib
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401

from pocketwatch import cli
from pocketwatch.platform import linux, macos, windows

WIN_EXE = r"C:\Users\Ada Lovelace\.local\bin\pocketwatchw.exe"


def ok(*_a, **_k):
    return subprocess.CompletedProcess([], 0, "", "")


def fail(*_a, **_k):
    return subprocess.CompletedProcess([], 1, "", "Failed to connect to bus")


class FakeKey:
    def __init__(self):
        self.values = {}

    def get(self, name):
        return self.values.get(name)

    def set(self, name, value):
        self.values[name] = value

    def delete(self, name):
        self.values.pop(name, None)


class Tmp(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.home = Path(d.name)


class Windows(Tmp):
    def test_windows_run_value_quotes_spaces(self):
        key = FakeKey()
        r = windows.install_run_entry([WIN_EXE, "start"], key)
        self.assertTrue(r.ok)
        self.assertEqual(key.values["Pocketwatch"], f'"{WIN_EXE}" start')

    def test_install_twice_is_idempotent(self):
        key = FakeKey()
        windows.install_run_entry([WIN_EXE, "start"], key)
        r = windows.install_run_entry([WIN_EXE, "start"], key)
        self.assertTrue(r.ok)
        self.assertIn("already", r.detail)

    def test_remove_when_absent(self):
        r = windows.remove_run_entry(FakeKey())
        self.assertTrue(r.ok)
        self.assertIn("nothing to remove", r.detail)

    def test_status(self):
        key = FakeKey()
        self.assertFalse(windows.run_entry_status(key).ok)
        windows.install_run_entry([WIN_EXE, "start"], key)
        self.assertTrue(windows.run_entry_status(key).ok)


class Mac(Tmp):
    def test_plist_program_arguments(self):
        run = mock.Mock(side_effect=ok)
        r = macos.install_launch_agent(["/Users/ada/.local/bin/pocketwatch", "start"], self.home, run=run, uid=501)
        self.assertTrue(r.ok)
        plist = plistlib.loads(macos.plist_path(self.home).read_bytes())
        self.assertEqual(plist["ProgramArguments"], ["/Users/ada/.local/bin/pocketwatch", "start"])
        self.assertTrue(plist["RunAtLoad"])
        self.assertEqual(plist["Label"], "io.github.rajivk16.pocketwatch")
        self.assertIn(["launchctl", "bootstrap", "gui/501", str(macos.plist_path(self.home))],
                      [c[0][0] for c in run.call_args_list])

    def test_install_twice_is_idempotent(self):
        cmd = ["/Users/ada/.local/bin/pocketwatch", "start"]
        macos.install_launch_agent(cmd, self.home, run=ok, uid=501)
        r = macos.install_launch_agent(cmd, self.home, run=ok, uid=501)
        self.assertTrue(r.ok)
        self.assertIn("already", r.detail)

    def test_remove_when_absent(self):
        r = macos.remove_launch_agent(self.home, run=ok, uid=501)
        self.assertTrue(r.ok)
        self.assertIn("nothing to remove", r.detail)


class Linux(Tmp):
    def test_systemd_unit_execstart_escapes(self):
        r = linux.install_autostart(["/home/zoë/my bin/pocketwatch", "start"], self.home, run=ok)
        self.assertTrue(r.ok)
        unit = linux.unit_path(self.home).read_text(encoding="utf-8")
        self.assertIn('ExecStart="/home/zoë/my bin/pocketwatch" start\n', unit)
        self.assertIn("Restart=on-failure", unit)

    def test_systemd_escapes_percent_and_quotes(self):
        self.assertEqual(linux.systemd_quote(['/a b/x"y', "100%"]), '"/a b/x\\"y" 100%%')

    def test_linux_falls_back_to_desktop_file(self):
        r = linux.install_autostart(["/home/zoë/my bin/pocketwatch", "start"], self.home, run=fail)
        self.assertTrue(r.ok)
        self.assertIn("autostart", r.detail)
        desktop = linux.desktop_path(self.home).read_text(encoding="utf-8")
        self.assertIn('Exec="/home/zoë/my bin/pocketwatch" start\n', desktop)
        self.assertFalse(linux.unit_path(self.home).exists())

    def test_install_twice_is_idempotent(self):
        cmd = ["/home/ada/.local/bin/pocketwatch", "start"]
        linux.install_autostart(cmd, self.home, run=ok)
        r = linux.install_autostart(cmd, self.home, run=ok)
        self.assertTrue(r.ok)
        self.assertIn("already", r.detail)

    def test_remove_when_absent(self):
        r = linux.remove_autostart(self.home, run=ok)
        self.assertTrue(r.ok)
        self.assertIn("nothing to remove", r.detail)


class StartCommand(unittest.TestCase):
    def test_start_command_uses_the_installed_entry_point(self):
        with mock.patch.object(cli.shutil, "which", side_effect=lambda n: f"/opt/bin/{n}"):
            cmd = cli.start_command()
        self.assertEqual(cmd[-1], "start")
        name = "pocketwatchw" if cli.os.name == "nt" else "pocketwatch"
        self.assertEqual(cmd[0], cli.os.path.abspath(f"/opt/bin/{name}"))

    def test_start_command_falls_back_to_the_module(self):
        with mock.patch.object(cli.shutil, "which", return_value=None):
            cmd = cli.start_command()
        self.assertEqual(cmd[-3:], ["-m", "pocketwatch", "start"])


if __name__ == "__main__":
    unittest.main()
