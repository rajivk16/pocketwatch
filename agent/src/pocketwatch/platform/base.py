"""What every OS provides to the agent: approving a phone, starting at login, the firewall, and readings.

The sampler, the pairing manager and the CLI talk only to a `Platform`; nothing else in the agent asks which OS
it runs on. Readers return the same dict shapes on every OS (see `docs/PROTOCOL.md`) or None when the OS does
not give that reading to a normal user. Nothing is ever guessed.
"""
from __future__ import annotations

import subprocess
from dataclasses import dataclass
from typing import Callable

APPROVE, DENY, TIMEOUT = "approve", "deny", "timeout"  # what an approver returns
DIALOG_TITLE = "Pocketwatch"

Approver = Callable[[str, str, float], str]


@dataclass
class Result:
    ok: bool
    detail: str
    fix: str | None = None
    reason: str = ""  # a machine-readable why, when callers act on it (e.g. "network-public")


def dialog_text(name: str, code: str) -> str:
    return (f"Pair the phone '{name}'?\n\nThe phone shows the code {code}. "
            "Approve only if it is the same.")


def run_quiet(args: list[str], timeout: float, **kw) -> subprocess.CompletedProcess:
    """Run a helper without a console window, capturing text output; never raises for a non-zero exit."""
    flags = 0x08000000 if subprocess.os.name == "nt" else 0  # CREATE_NO_WINDOW
    return subprocess.run(args, capture_output=True, text=True, timeout=timeout, check=False,
                          creationflags=flags, encoding="utf-8", errors="replace", **kw)


class Platform:
    """Defaults: nothing available. Each OS overrides what it can do."""

    name = "unknown"

    def gui_session(self) -> bool:
        return False

    def approver(self) -> Approver:
        from pocketwatch.platform.terminal import TerminalApproval
        return TerminalApproval()

    # start at login
    def autostart_install(self, cmd: list[str]) -> Result:
        return Result(False, "starting at login is not supported on this system")

    def autostart_remove(self) -> Result:
        return Result(True, "nothing to remove")

    def autostart_status(self) -> Result:
        return Result(False, "not supported on this system")

    # firewall
    def firewall_status(self, port: int) -> Result:
        return Result(True, "not checked on this system")

    def firewall_open(self, port: int) -> Result:
        return Result(True, "nothing to do")

    def firewall_close(self) -> Result:
        return Result(True, "nothing to remove")

    # readings
    def battery(self) -> dict | None:
        return None

    def wifi(self) -> dict | None:
        return None

    def sensors(self) -> dict | None:
        return None

    def gpu(self) -> dict | None:
        return None
