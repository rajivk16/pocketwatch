"""`pocketwatch setup`: everything a new laptop needs, safe to run again at any time.

Each step prints one line: `✓ step: what changed`, `– step: already done`, or `! step: what is wrong` with
the fix. Exit 1 when a step still needs the owner.
"""
from __future__ import annotations

import socket
import time

from pocketwatch import actions, app, home

DONE, SAME, FAIL = "✓", "–", "!"


class Steps:
    def __init__(self):
        self.failed = False

    def say(self, mark: str, step: str, detail: str, fix: str | None = None):
        print(f"{mark} {step}: {detail}")
        if fix:
            print(f"    fix: {fix}")
        if mark == FAIL:
            self.failed = True

    def result(self, step: str, r):
        if not r.ok:
            self.say(FAIL, step, r.detail, r.fix)
        elif "already" in r.detail or "nothing to remove" in r.detail:
            self.say(SAME, step, r.detail)
        else:
            self.say(DONE, step, r.detail)


def _confirm(question: str) -> bool:
    try:
        return input(f"{question} [Y/n] ").strip().lower() in ("", "y", "yes")
    except EOFError:
        return False


def _wait(running, port: int, seconds: float) -> bool:
    end = time.monotonic() + seconds
    while True:
        if running(port):
            return True
        if time.monotonic() >= end:
            return False
        time.sleep(0.25)


def run(plat, port: int, yes: bool = False, skip_firewall: bool = False, running=None, spawn=None,
        wait_s: float = 10.0) -> int:
    from pocketwatch import cli
    running = running or cli.already_running
    spawn = spawn or cli.spawn_detached
    steps = Steps()

    had_cert = app.cert_path().exists()
    app.prepare()
    steps.say(SAME if had_cert else DONE, "Certificate",
              "already done" if had_cert else f"created in {home.home()} (only you can read it)")

    had_actions = actions.actions_path().exists()
    actions.ensure_actions_file()
    steps.say(SAME if had_actions else DONE, "Actions",
              "already done" if had_actions else f"default actions written to {actions.actions_path()}")

    login = plat.autostart_install(cli.start_command(port))
    steps.result("Start at login", login)

    if skip_firewall:
        steps.say(SAME, "Firewall", "skipped (--skip-firewall)")
    else:
        fw = plat.firewall_status(port)
        if fw.ok:
            steps.say(SAME, "Firewall", f"already done ({fw.detail})", fw.fix)
        elif fw.reason == "network-public":  # the rules are fine; only the owner can change the network type
            steps.say(FAIL, "Firewall", fw.detail, fw.fix)
        elif plat.name == "windows" and not (yes or _confirm(
                "Open the Windows firewall for Pocketwatch on private networks? Windows will ask an administrator.")):
            steps.say(FAIL, "Firewall", fw.detail, "pocketwatch setup (and answer yes)")
        else:
            opened = plat.firewall_open(port)
            if not opened.ok:
                steps.result("Firewall", opened)
            else:
                after = plat.firewall_status(port)  # believe the firewall, not the script's exit code
                if after.ok:
                    steps.say(DONE, "Firewall", opened.detail, after.fix)
                else:
                    steps.say(FAIL, "Firewall", after.detail, after.fix)

    if running(port):
        steps.say(SAME, "Agent", f"already running on port {port}")
    else:
        if login.ok and "running now" in login.detail:
            _wait(running, port, min(wait_s, 5.0))
        if not running(port):
            spawn(cli.start_command(port))
        if _wait(running, port, wait_s):
            steps.say(DONE, "Agent", f"running on port {port}")
        else:
            steps.say(FAIL, "Agent", f"did not answer within {wait_s:.0f} s; its log is {home.state_file('agent.log')}",
                      f"pocketwatch start --port {port} (shows the error)")

    print(f"\nNext: open Pocketwatch on your phone (same Wi-Fi) and tap {socket.gethostname()}.")
    print("Approve on this laptop when it asks. No dialog? Run: pocketwatch approve")
    print("Not listed in the app? Run: pocketwatch pair  (shows a QR code to scan instead)")
    return 1 if steps.failed else 0
