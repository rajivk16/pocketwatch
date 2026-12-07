"""`pocketwatch uninstall`: stop the agent and take back everything setup added. Safe to run twice.

It stops only this user's `pocketwatch start` processes serving the given port, and `--purge` deletes only the
files the agent itself writes, leaving the folder in place if anything else is in it.
"""
from __future__ import annotations

import os
import re

from pocketwatch import discovery, home
from pocketwatch.setup import DONE, FAIL, SAME, Steps, _confirm

ENTRY_POINTS = ("pocketwatch", "pocketwatchw")
STATE_FILES = ("cert.pem", "key.pem", "token", "devices.json", "actions.json", "runs.log", "pair.png", "paired",
               "history.json", "history.json.bad", "history.json.tmp", "approval.json", "approval.json.tmp",
               "decision", "decision.tmp", "agent.log", "sensors.json")


def _stem(arg: str) -> str:
    name = re.split(r"[\\/]", arg)[-1].lower()
    return name[:-4] if name.endswith(".exe") else name


def _command(args: list[str]) -> list[str] | None:
    """The arguments after the pocketwatch program itself, or None if this is not a pocketwatch process.

    Matches `pocketwatch …`, a Python launching the entry point (`python …/pocketwatchw.exe …`, how uv's
    launchers start it) and `python -m pocketwatch …`; never a mere argument that happens to be named so."""
    if args and _stem(args[0]) in ENTRY_POINTS:
        return args[1:]
    if len(args) > 1 and _stem(args[0]).startswith("python") and _stem(args[1]) in ENTRY_POINTS:
        return args[2:]
    if len(args) > 2 and _stem(args[0]).startswith("python") and args[1] == "-m" and args[2] == "pocketwatch":
        return args[3:]
    return None


def _serves(rest: list[str], port: int) -> bool:
    if not rest or rest[0] != "start":
        return False
    served = discovery.DEFAULT_PORT
    if "--port" in rest:
        i = rest.index("--port")
        try:
            served = int(rest[i + 1])
        except (IndexError, ValueError):
            return False
    return served == port


def _me() -> str | None:
    try:
        import psutil
        return psutil.Process().username()
    except Exception:  # noqa: BLE001
        return None


def find_agents(port: int = discovery.DEFAULT_PORT, procs=None, me: int = None, user: str = None) -> list:
    """This user's `pocketwatch start` processes serving `port` (the uv launcher and the Python it starts)."""
    import psutil
    me = os.getpid() if me is None else me
    user = _me() if user is None else user
    procs = procs or (lambda: psutil.process_iter(["pid", "cmdline", "username"]))
    found = []
    for p in procs():
        try:
            info = p.info
            if info.get("pid") == me or (user and info.get("username") and info["username"] != user):
                continue
            rest = _command([str(a) for a in info.get("cmdline") or []])
            if rest is not None and _serves(rest, port):
                found.append(p)
        except Exception:  # noqa: BLE001 - a process that vanished or is not ours to read
            continue
    return found


def _stop(procs) -> tuple[int, int]:
    """(stopped, refused)."""
    stopped, refused, alive = 0, 0, []
    for p in procs:
        try:
            p.terminate()
            alive.append(p)
        except Exception as e:  # noqa: BLE001
            if type(e).__name__ == "NoSuchProcess":
                continue
            refused += 1
    try:
        import psutil
        _, still = psutil.wait_procs(alive, timeout=5)
        for p in still:
            p.kill()
    except Exception:  # noqa: BLE001 - fakes in tests, or processes already gone
        pass
    stopped = len(alive)
    return stopped, refused


def _purge(steps: Steps, yes: bool):
    folder = home.home()
    ours = [folder / n for n in STATE_FILES if (folder / n).exists()]
    if not ours:
        steps.say(SAME, "State folder", "nothing to remove")
        return
    if not (yes or _confirm(f"Delete Pocketwatch's files in {folder}? Every paired phone will need to pair again.")):
        steps.say(SAME, "State folder", f"kept {folder}")
        return
    for f in ours:
        f.unlink(missing_ok=True)
    others = sorted(p.name for p in folder.iterdir()) if folder.exists() else []
    if others:
        steps.say(DONE, "State folder", f"removed Pocketwatch's files; kept {', '.join(others[:5])} in {folder}")
    else:
        folder.rmdir()
        steps.say(DONE, "State folder", f"removed {folder}")


def run(plat, port: int = discovery.DEFAULT_PORT, purge: bool = False, yes: bool = False, agents=None) -> int:
    steps = Steps()
    steps.result("Start at login", plat.autostart_remove())

    procs = agents() if agents else find_agents(port)
    stopped, refused = _stop(procs)
    if refused:
        steps.say(FAIL, "Agent", f"could not stop {refused} process{'es' if refused != 1 else ''} (not yours?)",
                  "stop it from the account that started it")
    elif stopped:
        steps.say(DONE, "Agent", f"stopped ({stopped} process{'es' if stopped != 1 else ''})")
    else:
        steps.say(SAME, "Agent", "nothing to remove (not running)")

    if plat.name == "windows" and not yes and not _confirm(
            "Remove the Pocketwatch firewall rules if there are any? Windows will ask an administrator."):
        steps.say(SAME, "Firewall", "left as is")
    else:
        steps.result("Firewall", plat.firewall_close())

    if purge:
        _purge(steps, yes)
    elif home.home().exists():
        steps.say(SAME, "State folder", f"kept {home.home()} (pocketwatch uninstall --purge deletes it)")
    else:
        steps.say(SAME, "State folder", "nothing to remove")

    print("\nTo remove the program itself: uv tool uninstall pocketwatch")
    return 1 if steps.failed else 0
