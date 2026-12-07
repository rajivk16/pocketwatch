"""The `pocketwatch` command.

    pocketwatch setup            set this laptop up: login entry, firewall, start (safe to run again)
    pocketwatch doctor           what works here, what this OS does not give, what to fix
    pocketwatch uninstall        stop and remove what setup added (--purge also deletes pairings)
    pocketwatch start            serve the phone (what the login entry runs)
    pocketwatch status           is the agent running, on which port, how many phones
    pocketwatch pair             show the pairing QR code (fallback to tapping the laptop in the app)
    pocketwatch devices          list paired phones;  pocketwatch revoke ID  removes one
    pocketwatch approve          answer a waiting pairing request when no dialog could be shown
    pocketwatch rotate           new certificate, token and device list (every phone pairs again)
    pocketwatch version

The pre-1.0 flags (--pair, --devices, --revoke ID, --rotate) still work.
"""
from __future__ import annotations

import argparse
import json
import os
import shutil
import ssl
import subprocess
import sys
import time
import urllib.request

import pocketwatch
from pocketwatch import app
from pocketwatch import discovery

BIND_RETRY_S = 5.0
LEGACY = {"--pair": "pair", "--devices": "devices", "--revoke": "revoke", "--rotate": "rotate"}


def already_running(port: int) -> bool:
    """True if this laptop's own agent answers /hello on the port (same certificate fingerprint)."""
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE  # loopback probe of our own agent; the fingerprint is compared below
    try:
        with urllib.request.urlopen(f"https://127.0.0.1:{port}/hello", timeout=1.5, context=ctx) as r:
            hello = json.loads(r.read(4096))
    except (OSError, ValueError):
        return False
    try:
        mine = app.cert_fingerprint()
    except OSError:
        return False
    return isinstance(hello, dict) and hello.get("fp") == mine


def start_command(port: int = discovery.DEFAULT_PORT) -> list[str]:
    """The command the login entry runs: the installed entry point (windowless on Windows), else the module."""
    tail = ["start"] + ([] if port == discovery.DEFAULT_PORT else ["--port", str(port)])
    if os.name == "nt":
        exe = shutil.which("pocketwatchw")
        if exe:
            return [os.path.abspath(exe), *tail]
        pythonw = os.path.join(os.path.dirname(sys.executable), "pythonw.exe")
        return [pythonw if os.path.exists(pythonw) else sys.executable, "-m", "pocketwatch", *tail]
    exe = shutil.which("pocketwatch")
    if exe:
        return [os.path.abspath(exe), *tail]
    return [sys.executable, "-m", "pocketwatch", *tail]


def spawn_detached(cmd: list[str]) -> None:
    """Start the agent in the background, outliving this terminal; its output goes to agent.log."""
    from pocketwatch import home
    home.ensure_home()
    log = open(home.state_file("agent.log"), "ab")  # noqa: SIM115 - handed to the child
    # cwd: the state folder, never wherever setup ran from (Windows searches the current folder for programs).
    kw = {"stdin": subprocess.DEVNULL, "stdout": log, "stderr": log, "close_fds": True, "cwd": str(home.home())}
    if os.name == "nt":
        kw["creationflags"] = 0x00000008 | 0x00000200 | 0x08000000  # DETACHED, NEW_PROCESS_GROUP, NO_WINDOW
    else:
        kw["start_new_session"] = True
    subprocess.Popen(cmd, **kw)  # noqa: S603 - our own entry point, no shell
    log.close()


def _parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(prog="pocketwatch", description="Your laptop, in your pocket.")
    sub = ap.add_subparsers(dest="cmd", metavar="command")
    start = sub.add_parser("start", help="serve the phone (what the login entry runs)")
    start.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    start.add_argument("--host", help="address the phone should use (default: this machine's LAN address)")
    status = sub.add_parser("status", help="is the agent running")
    status.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    pair = sub.add_parser("pair", help="show the pairing QR code")
    pair.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    pair.add_argument("--host")
    sub.add_parser("devices", help="list paired phones")
    revoke = sub.add_parser("revoke", help="remove a paired phone")
    revoke.add_argument("id")
    rotate = sub.add_parser("rotate", help="new certificate and device list (re-pair every phone)")
    rotate.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    rotate.add_argument("--host")
    approve = sub.add_parser("approve", help="answer a waiting pairing request from this terminal")
    choice = approve.add_mutually_exclusive_group()
    choice.add_argument("--yes", action="store_true", help="allow without asking")
    choice.add_argument("--no", action="store_true", help="deny without asking")
    setup = sub.add_parser("setup", help="set this laptop up (safe to run again)")
    setup.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    setup.add_argument("--yes", action="store_true", help="answer yes to every question")
    setup.add_argument("--skip-firewall", action="store_true", help="leave the firewall alone")
    doctor = sub.add_parser("doctor", help="what works on this laptop and what to fix")
    doctor.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    doctor.add_argument("--json", action="store_true", help="machine-readable output")
    uninstall = sub.add_parser("uninstall", help="stop the agent and remove what setup added")
    uninstall.add_argument("--port", type=int, default=discovery.DEFAULT_PORT)
    uninstall.add_argument("--purge", action="store_true", help="also delete the state folder (pairings, certificate)")
    uninstall.add_argument("--yes", action="store_true", help="answer yes to every question")
    sub.add_parser("version", help="print the version")
    return ap


def _legacy(argv: list[str]) -> list[str]:
    if argv and argv[0] in LEGACY:
        return [LEGACY[argv[0]], *argv[1:]]
    return argv


def main(argv: list[str] | None = None) -> int:
    # Windows looks for programs in the current folder before PATH (shutil.which and CreateProcess both): a planted
    # nvidia-smi.exe or claude.exe in Downloads or a cloned repo would run as the owner. This turns that off.
    os.environ["NoDefaultCurrentDirectoryInExePath"] = "1"
    argv = _legacy(list(sys.argv[1:] if argv is None else argv))
    if hasattr(sys.stdout, "reconfigure"):
        try:
            sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    ap = _parser()
    try:
        a = ap.parse_args(argv)
    except SystemExit as e:  # argparse: --help is 0, a usage error is 2
        return int(e.code or 0)
    if a.cmd is None:
        ap.print_help()
        return 0
    return COMMANDS[a.cmd](a)


def _version(a) -> int:
    print(pocketwatch.__version__)
    return 0


def _devices(a) -> int:
    app.print_devices(app.device_store())
    return 0


def _revoke(a) -> int:
    store = app.device_store()
    print("Revoked." if store.revoke(a.id) else f"No device with id {a.id}.")
    app.print_devices(store)
    return 0


def _show_pairing(a, rotate: bool) -> int:
    store = app.prepare(rotate)
    host = a.host or app.lan_ip()
    # Never a new certificate here: phones pin it by fingerprint (not by address), so a reissue would only break
    # every paired phone. `rotate` (above, through prepare) is the one way to replace it.
    app.show_pairing(host, a.port)
    return 0


def _approve(a) -> int:
    from pocketwatch.platform import terminal
    req = terminal.pending()
    if req is None:
        print("No pairing request is waiting. Tap your laptop in the Pocketwatch app first.")
        return 1
    print(f"The phone '{req.get('name', 'Phone')}' wants to pair and shows the code {req.get('code', '????')}.")
    if a.yes or a.no:
        allow = a.yes
    else:
        try:
            allow = input("Allow it only if the phone shows the same code. Allow? [y/N] ").strip().lower() in ("y", "yes")
        except EOFError:
            allow = False
    if not terminal.decide(allow, str(req.get("nonce", ""))):
        print("That request expired or was replaced before the answer arrived; nothing was approved. "
              "Run pocketwatch approve again.")
        return 1
    print("Allowed." if allow else "Denied.")
    return 0


def _status(a) -> int:
    running = already_running(a.port)
    phones = app.device_store().count() if app.cert_path().exists() else 0
    print(f"Pocketwatch {pocketwatch.__version__}: {'running' if running else 'not running'} on port {a.port}, "
          f"{phones} paired phone{'' if phones == 1 else 's'}")
    return 0


def _start(a) -> int:
    if already_running(a.port):
        print(f"Pocketwatch is already running on port {a.port}.")
        return 0
    store = app.prepare(False)
    host = a.host or app.lan_ip()
    print(f"Pocketwatch agent on https://{host}:{a.port}  (pocketwatch pair shows the pairing code)")
    try:
        app.serve(a.port, store)
    except OSError as e:
        # Lost a race to another agent that was still starting? Give it a moment to answer.
        end = time.monotonic() + BIND_RETRY_S
        while time.monotonic() < end:
            if already_running(a.port):
                print(f"Pocketwatch is already running on port {a.port}.")
                return 0
            time.sleep(0.5)
        print(f"Could not listen on port {a.port}: {e}. Another program is using it; try --port.", file=sys.stderr)
        return 1
    return 0


def _setup(a) -> int:
    from pocketwatch import platform, setup
    return setup.run(platform.current(), a.port, yes=a.yes, skip_firewall=a.skip_firewall)


def _doctor(a) -> int:
    from pocketwatch import doctor, platform
    return doctor.main(platform.current(), a.port, as_json=a.json)


def _uninstall(a) -> int:
    from pocketwatch import platform, uninstall
    return uninstall.run(platform.current(), a.port, purge=a.purge, yes=a.yes)


COMMANDS = {
    "start": _start, "status": _status, "pair": lambda a: _show_pairing(a, False),
    "rotate": lambda a: _show_pairing(a, True), "devices": _devices, "revoke": _revoke, "version": _version,
    "approve": _approve, "setup": _setup, "doctor": _doctor, "uninstall": _uninstall,
}
