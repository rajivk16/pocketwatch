"""Firewall status and setup per OS, from captured command output (nothing touches the real firewall)."""
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

import support  # noqa: F401

from pocketwatch.platform import linux, macos, windows

PROGRAMS = [r"C:\Users\Ada Lovelace\AppData\Roaming\uv\python\cpython-3.12\python.exe",
            r"C:\Users\Ada Lovelace\AppData\Roaming\uv\python\cpython-3.12\pythonw.exe"]


def done(code=0, out=""):
    return subprocess.CompletedProcess([], code, out, "")


class Windows(unittest.TestCase):
    def test_no_rules_needs_setup(self):
        r = windows.parse_firewall(json.dumps({"allow": [], "block": []}), 8765, PROGRAMS)
        self.assertFalse(r.ok)
        self.assertEqual(r.fix, "pocketwatch setup")

    def test_all_rules_present_is_ok(self):
        names = windows.rule_names(8765, PROGRAMS)
        r = windows.parse_firewall(json.dumps({"allow": names, "block": []}), 8765, PROGRAMS)
        self.assertTrue(r.ok)

    def test_a_block_rule_wins_over_allow(self):
        names = windows.rule_names(8765, PROGRAMS)
        r = windows.parse_firewall(json.dumps({"allow": names, "block": ["python"]}), 8765, PROGRAMS)
        self.assertFalse(r.ok)
        self.assertIn("block", r.detail)

    def test_single_values_from_convertto_json(self):
        # ConvertTo-Json turns a one-item array into a bare string
        r = windows.parse_firewall(json.dumps({"allow": "Pocketwatch (TCP 8765)", "block": None}), 8765, PROGRAMS)
        self.assertFalse(r.ok)

    def test_public_network_profile_needs_private(self):
        names = windows.rule_names(8765, PROGRAMS)
        r = windows.parse_firewall(json.dumps({"allow": names, "block": [], "category": ["Public"]}), 8765, PROGRAMS)
        self.assertFalse(r.ok)
        self.assertEqual(r.reason, "network-public")
        self.assertIn("Private", r.fix)
        for good in ("Private", "DomainAuthenticated"):
            ok = windows.parse_firewall(json.dumps({"allow": names, "block": [], "category": [good]}), 8765, PROGRAMS)
            self.assertTrue(ok.ok, good)

    def test_status_judges_the_adapter_that_holds_the_lan_address(self):
        self.assertIn("PW_FW_IP", windows.STATUS_SCRIPT)
        self.assertIn("Get-NetIPAddress", windows.STATUS_SCRIPT)

    def test_rules_cover_private_and_domain_and_only_our_ports(self):
        script = windows.FIREWALL_SCRIPT.read_text(encoding="utf-8")
        self.assertIn("-Profile Private,Domain", script)
        self.assertIn("-LocalPort 5353", script)
        self.assertEqual(script.count("-LocalPort $Port"), 2)  # the port rule and the TCP program rule

    def test_garbage_output_is_unknown_not_a_crash(self):
        r = windows.parse_firewall("not json", 8765, PROGRAMS)
        self.assertFalse(r.ok)

    def test_rule_names_cover_port_and_both_programs(self):
        names = windows.rule_names(8765, PROGRAMS)
        self.assertIn("Pocketwatch (TCP 8765)", names)
        self.assertIn("Pocketwatch (TCP, pythonw.exe)", names)
        self.assertIn("Pocketwatch (UDP, python.exe)", names)

    def test_elevated_command_passes_programs_safely(self):
        args = windows.elevated_command("open", 8765, PROGRAMS)
        self.assertEqual(args[0], windows.POWERSHELL)  # by full path: never a powershell.exe found elsewhere
        self.assertTrue(windows.POWERSHELL.lower().endswith("\\system32\\windowspowershell\\v1.0\\powershell.exe"))
        self.assertIn(windows.POWERSHELL, args[-1])  # the elevated one too
        joined = " ".join(args)
        self.assertIn("-Verb RunAs", joined)
        self.assertIn("-EncodedCommand", joined)  # the elevated command travels encoded: no splitting on spaces
        self.assertNotIn("Ada Lovelace", joined)
        inner = windows.inner_command("open", 8765, PROGRAMS + ["C:\\it's here\\python.exe"])
        self.assertIn("'C:\\Users\\Ada Lovelace\\AppData\\Roaming\\uv\\python\\cpython-3.12\\python.exe'", inner)
        self.assertIn("'C:\\it''s here\\python.exe'", inner)  # PowerShell single-quote escaping

    def test_the_elevated_command_carries_the_script_itself(self):
        # Read before the UAC prompt and sent inside the encoded command: the elevated PowerShell never opens a
        # file in the user's own (writable) folders, so nothing can swap it between the prompt and the run.
        inner = windows.inner_command("close", 8765, PROGRAMS)
        self.assertNotIn(str(windows.FIREWALL_SCRIPT), inner)
        self.assertIn("New-NetFirewallRule", inner)
        self.assertTrue(inner.startswith("& {"))
        self.assertIn("-Action close -Port 8765", inner)

    def test_close_without_rules_never_asks_for_admin(self):
        calls = []

        def run(args, timeout, **_):
            calls.append(args)
            return done(0, "0\n")
        r = windows.firewall_close(run=run)
        self.assertTrue(r.ok)
        self.assertIn("nothing to remove", r.detail)
        self.assertEqual(len(calls), 1)
        self.assertNotIn("RunAs", " ".join(calls[0]))

    def test_close_with_rules_elevates(self):
        calls = []

        def run(args, timeout, **_):
            calls.append(args)
            return done(0, "3\n")
        windows.firewall_close(run=run)
        self.assertIn("RunAs", " ".join(calls[-1]))

    def test_bundled_script_ships_with_the_package(self):
        self.assertTrue(windows.FIREWALL_SCRIPT.exists())


class Mac(unittest.TestCase):
    def test_firewall_disabled_is_ok(self):
        r = macos.parse_socketfilterfw("Firewall is disabled. (State = 0)\n")
        self.assertTrue(r.ok)

    def test_firewall_enabled_says_click_allow(self):
        r = macos.parse_socketfilterfw("Firewall is enabled. (State = 1)\n")
        self.assertTrue(r.ok)
        self.assertIn("Allow", r.detail)
        self.assertIn("socketfilterfw", r.fix)

    def test_unknown_output(self):
        self.assertFalse(macos.parse_socketfilterfw("").ok)


class Linux(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.etc = Path(d.name)

    def status(self, ufw_conf=None, active=()):
        if ufw_conf is not None:
            (self.etc / "ufw").mkdir()
            (self.etc / "ufw" / "ufw.conf").write_text(ufw_conf)

        def run(args, timeout, **_):
            return done(0 if args[-1] in active else 3, "active" if args[-1] in active else "inactive")
        return linux.firewall_status(8765, etc=self.etc, run=run)

    def test_ufw_enabled_is_advice_not_a_failure(self):
        r = self.status("ENABLED=yes\n", active=("ufw",))
        self.assertTrue(r.ok)  # the rules cannot be read without root, so this could never be confirmed
        self.assertEqual(r.fix, "sudo ufw allow 8765/tcp && sudo ufw allow 5353/udp")

    def test_ufw_installed_but_disabled_is_ok(self):
        self.assertTrue(self.status("ENABLED=no\n", active=("ufw",)).ok)

    def test_firewalld_active_gives_the_command(self):
        r = self.status(active=("firewalld",))
        self.assertTrue(r.ok)
        self.assertIn("firewall-cmd", r.fix)
        self.assertIn("8765/tcp", r.fix)

    def test_no_firewall(self):
        r = self.status()
        self.assertTrue(r.ok)
        self.assertIn("no firewall", r.detail)


if __name__ == "__main__":
    unittest.main()
