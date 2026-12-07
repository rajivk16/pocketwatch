"""setup, doctor and uninstall against a fake platform: idempotent, honest about missing readings."""
import contextlib
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401

from pocketwatch import cli, doctor, setup, uninstall
from pocketwatch.platform.base import Platform, Result


class FakePlatform(Platform):
    name = "linux"

    def __init__(self, sensors=None, firewall_ok=True):
        self.login = False
        self._sensors, self.firewall_ok = sensors, firewall_ok
        self.firewall_opened = 0

    def autostart_install(self, cmd):
        if self.login:
            return Result(True, "already starts at login")
        self.login = True
        return Result(True, "starts when you log in")

    def autostart_remove(self):
        if not self.login:
            return Result(True, "nothing to remove")
        self.login = False
        return Result(True, "removed the login entry")

    def autostart_status(self):
        return Result(self.login, "starts at login" if self.login else "does not start at login")

    def firewall_status(self, port):
        return Result(self.firewall_ok, "no firewall active" if self.firewall_ok else "ufw is on",
                      None if self.firewall_ok else "sudo ufw allow 8765/tcp")

    def firewall_open(self, port):
        self.firewall_opened += 1
        return self.firewall_status(port)

    def sensors(self):
        return self._sensors


def capture(fn, *a, **k):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        code = fn(*a, **k)
    return code, out.getvalue()


class Home(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.home = Path(d.name)
        env = mock.patch.dict(os.environ, {"PW_HOME": d.name})
        env.start()
        self.addCleanup(env.stop)


class Setup(Home):
    def test_setup_twice_is_all_already_done(self):
        plat, alive = FakePlatform(), [False]
        spawn = mock.Mock(side_effect=lambda cmd: alive.__setitem__(0, True))
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: alive[0], spawn=spawn, wait_s=1)
        self.assertEqual(code, 0, out)
        self.assertIn("✓", out)
        spawn.assert_called_once()
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: alive[0], spawn=spawn, wait_s=1)
        self.assertEqual(code, 0, out)
        self.assertNotIn("✓", out)
        self.assertGreaterEqual(out.count("already"), 4)
        spawn.assert_called_once()

    def test_setup_prints_the_firewall_fix_it_cannot_apply(self):
        plat = FakePlatform(firewall_ok=False)
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: True, spawn=mock.Mock(), wait_s=1)
        self.assertEqual(code, 1)
        self.assertIn("sudo ufw allow 8765/tcp", out)

    def test_advice_with_ok_status_does_not_fail_setup(self):
        plat = FakePlatform()
        plat.firewall_status = lambda port: Result(True, "ufw is on: if the phone cannot connect, allow the port",
                                                   "sudo ufw allow 8765/tcp")
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: True, spawn=mock.Mock(), wait_s=1)
        self.assertEqual(code, 0, out)
        self.assertIn("sudo ufw allow 8765/tcp", out)

    def test_a_public_network_is_explained_without_asking_for_admin(self):
        plat = FakePlatform()
        plat.name = "windows"
        plat.firewall_status = lambda port: Result(False, "this network is marked Public", "Mark it Private",
                                                   reason="network-public")
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: True, spawn=mock.Mock(), wait_s=1)
        self.assertEqual(code, 1)
        self.assertEqual(plat.firewall_opened, 0)
        self.assertIn("Mark it Private", out)

    def test_after_opening_the_firewall_the_status_is_read_again(self):
        plat = FakePlatform(firewall_ok=False)
        plat.name = "windows"
        plat.firewall_open = lambda port: Result(True, "firewall opened")
        code, out = capture(setup.run, plat, 8765, yes=True, running=lambda port: True, spawn=mock.Mock(), wait_s=1)
        self.assertEqual(code, 1)  # the second read still says blocked: setup must not claim success
        self.assertIn("ufw is on", out)

    def test_skip_firewall(self):
        plat = FakePlatform(firewall_ok=False)
        code, out = capture(setup.run, plat, 8765, yes=True, skip_firewall=True, running=lambda port: True,
                            spawn=mock.Mock(), wait_s=1)
        self.assertEqual(code, 0, out)
        self.assertEqual(plat.firewall_opened, 0)

    def test_agent_that_never_answers_is_reported(self):
        code, out = capture(setup.run, FakePlatform(), 8765, yes=True, running=lambda port: False, spawn=mock.Mock(),
                            wait_s=0.2)
        self.assertEqual(code, 1)
        self.assertIn("agent.log", out)

    def test_start_command_carries_a_non_default_port(self):
        self.assertEqual(cli.start_command(8771)[-3:], ["start", "--port", "8771"])
        self.assertEqual(cli.start_command(8765)[-1], "start")


class Uninstall(Home):
    def test_uninstall_with_nothing_installed(self):
        code, out = capture(uninstall.run, FakePlatform(), 8765, purge=False, yes=True, agents=lambda: [])
        self.assertEqual(code, 0)
        self.assertIn("nothing to remove", out)
        self.assertIn("uv tool uninstall pocketwatch", out)

    def test_nothing_to_remove_is_not_reported_as_a_change(self):
        import shutil
        shutil.rmtree(self.home)
        code, out = capture(uninstall.run, FakePlatform(), 8765, purge=False, yes=True, agents=lambda: [])
        self.assertNotIn("✓", out)
        self.assertNotIn("kept", out)

    def test_uninstall_stops_agents_and_purges(self):
        (self.home / "cert.pem").write_text("x")
        proc = mock.Mock()
        plat = FakePlatform()
        plat.login = True
        code, out = capture(uninstall.run, plat, 8765, purge=True, yes=True, agents=lambda: [proc])
        self.assertEqual(code, 0, out)
        proc.terminate.assert_called_once()
        self.assertFalse(self.home.exists())

    def proc(self, pid, cmdline, user="ada"):
        return mock.Mock(pid=pid, info={"cmdline": cmdline, "pid": pid, "username": user})

    def test_find_agents_matches_only_our_start_processes(self):
        procs = [self.proc(1, ["/x/pocketwatch", "start"]),
                 self.proc(2, ["python", "-m", "pocketwatch", "start"]),
                 self.proc(3, ["vim", "pocketwatch-notes.txt"]),
                 self.proc(4, ["/x/pocketwatch", "doctor"]),
                 self.proc(5, None),
                 self.proc(6, ["npm", "--prefix", "/home/ada/src/pocketwatch", "start"]),
                 self.proc(7, [r"C:\py\python.exe", r"C:\Users\ada\.local\bin\pocketwatchw.exe", "start"]),
                 self.proc(8, ["/x/pocketwatch", "start", "--port", "8771"]),
                 self.proc(9, ["/x/pocketwatch", "start"], user="someone-else")]
        found = uninstall.find_agents(8765, procs=lambda: procs, me=99, user="ada")
        self.assertEqual([p.pid for p in found], [1, 2, 7])
        self.assertEqual([p.pid for p in uninstall.find_agents(8771, procs=lambda: procs, me=99, user="ada")], [8])

    def test_purge_removes_only_our_files(self):
        for name in ("cert.pem", "key.pem", "token", "devices.json", "history.json", "agent.log"):
            (self.home / name).write_text("x")
        (self.home / "my-notes.txt").write_text("keep me")
        code, out = capture(uninstall.run, FakePlatform(), 8765, purge=True, yes=True, agents=lambda: [])
        self.assertEqual(code, 0, out)
        self.assertEqual([p.name for p in self.home.iterdir()], ["my-notes.txt"])
        self.assertIn("my-notes.txt", out)

    def test_a_process_we_may_not_stop_is_reported(self):
        import psutil
        stubborn = mock.Mock()
        stubborn.terminate.side_effect = psutil.AccessDenied()
        code, out = capture(uninstall.run, FakePlatform(), 8765, purge=False, yes=True, agents=lambda: [stubborn])
        self.assertEqual(code, 1)
        self.assertIn("could not stop", out)


class Doctor(Home):
    def test_missing_cpu_temperature_is_unavailable_with_a_reason(self):
        rows = {c.name: c for c in doctor.checks(FakePlatform(sensors=None), 8765, running=lambda p: False)}
        self.assertEqual(rows["CPU temperature"].state, "unavailable")
        self.assertIn("sensors-detect", rows["CPU temperature"].detail)

    def test_kernel_temperature_is_ok(self):
        sensors = {"cpu_temp_c": 61.0, "fan_rpm": [2200], "source": "kernel"}
        rows = {c.name: c for c in doctor.checks(FakePlatform(sensors=sensors), 8765, running=lambda p: True)}
        self.assertEqual((rows["CPU temperature"].state, rows["Fans"].state), ("ok", "ok"))
        self.assertIn("61", rows["CPU temperature"].detail)

    def test_json_has_every_row(self):
        with mock.patch.object(doctor, "checks", return_value=doctor.checks(FakePlatform(), 8765, running=lambda p: False)):
            code, out = capture(doctor.main, FakePlatform(), 8765, as_json=True)
        names = [r["name"] for r in json.loads(out)]
        self.assertEqual(len(names), 12)
        self.assertIn("Claude Code", names)
        self.assertEqual(code, 1)  # the agent is not running: a fix row exists


if __name__ == "__main__":
    unittest.main()
