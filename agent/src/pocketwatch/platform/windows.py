"""Windows: a topmost MessageBox for approval, a per-user Run entry to start at login, the firewall rules, and
the readings Windows gives a normal user (HWiNFO or a sensor helper for temperatures)."""
from __future__ import annotations

import base64
import json
import os
import subprocess
import sys
from pathlib import Path

from pocketwatch.platform.base import APPROVE, DENY, DIALOG_TITLE, TIMEOUT, Platform, Result, dialog_text, run_quiet
from pocketwatch.platform.terminal import TerminalApproval

MB_YESNO, MB_ICONQUESTION, MB_DEFBUTTON2 = 0x4, 0x20, 0x100
MB_SYSTEMMODAL, MB_SETFOREGROUND, MB_TOPMOST = 0x1000, 0x10000, 0x40000
IDYES, IDNO, MB_TIMEDOUT = 6, 7, 32000


def windows_dialog(name: str, code: str, timeout_s: float) -> str:
    """Topmost Yes/No box in the user's session; no answer within the timeout counts as a timeout.

    MessageBoxTimeoutW is undocumented but has been stable since Windows XP; MessageBoxW is the fallback.
    Defaults to No so a stray Enter key denies."""
    import ctypes
    from ctypes import wintypes

    # Topmost and in front so the owner sees it, default No; not system-modal, so it never seizes the desktop.
    flags = MB_YESNO | MB_ICONQUESTION | MB_DEFBUTTON2 | MB_TOPMOST | MB_SETFOREGROUND
    user32 = ctypes.windll.user32
    text = dialog_text(name, code)
    try:
        box = user32.MessageBoxTimeoutW
        box.argtypes = [wintypes.HWND, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.UINT, wintypes.WORD,
                        wintypes.DWORD]
        box.restype = ctypes.c_int
        answer = box(None, text, DIALOG_TITLE, flags, 0, int(timeout_s * 1000))
    except AttributeError:
        answer = user32.MessageBoxW(None, text, DIALOG_TITLE, flags)
    return {IDYES: APPROVE, MB_TIMEDOUT: TIMEOUT}.get(answer, DENY)


def session_id() -> int | None:
    """The Terminal Services session of this process: 0 is the services session (no desktop), e.g. over SSH."""
    if os.name != "nt":
        return None
    import ctypes
    from ctypes import wintypes

    sid = wintypes.DWORD()
    ok = ctypes.windll.kernel32.ProcessIdToSessionId(os.getpid(), ctypes.byref(sid))
    return sid.value if ok else None


RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
RUN_VALUE = "Pocketwatch"


class RunKey:
    """The per-user Run key: entries start when this user logs in; writing it needs no admin rights."""

    def _open(self, access):
        import winreg
        return winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, access)

    def get(self, name: str) -> str | None:
        import winreg
        try:
            with self._open(winreg.KEY_READ) as k:
                value, _ = winreg.QueryValueEx(k, name)
                return value if isinstance(value, str) else None
        except OSError:
            return None

    def set(self, name: str, value: str):
        import winreg
        with self._open(winreg.KEY_SET_VALUE) as k:
            winreg.SetValueEx(k, name, 0, winreg.REG_SZ, value)

    def delete(self, name: str):
        import winreg
        try:
            with self._open(winreg.KEY_SET_VALUE) as k:
                winreg.DeleteValue(k, name)
        except FileNotFoundError:
            pass


def install_run_entry(cmd: list[str], key=None) -> Result:
    key = key or RunKey()
    line = subprocess.list2cmdline(cmd)
    if key.get(RUN_VALUE) == line:
        return Result(True, "already starts at login")
    key.set(RUN_VALUE, line)
    return Result(True, "starts when you log in (Run entry for this user)")


def remove_run_entry(key=None) -> Result:
    key = key or RunKey()
    if key.get(RUN_VALUE) is None:
        return Result(True, "nothing to remove")
    key.delete(RUN_VALUE)
    return Result(True, "removed the login entry")


def run_entry_status(key=None) -> Result:
    line = (key or RunKey()).get(RUN_VALUE)
    if line is None:
        return Result(False, "does not start at login", "pocketwatch setup")
    return Result(True, f"starts at login: {line}")


FIREWALL_SCRIPT = Path(__file__).with_name("firewall_windows.ps1")
PRIVATE_HOW = ("Mark this network as Private: Settings > Network & internet > Wi-Fi > your network > "
               "Network profile type > Private")
STATUS_SCRIPT = r"""$ErrorActionPreference = 'SilentlyContinue'
$progs = $env:PW_FW_PROGRAMS -split '\|'
$allow = @(Get-NetFirewallRule -DisplayName 'Pocketwatch (*' | Where-Object { $_.Enabled -eq 'True' -and $_.Action -eq 'Allow' } | ForEach-Object { $_.DisplayName })
$block = @(Get-NetFirewallApplicationFilter | Where-Object { $progs -contains $_.Program } | Get-NetFirewallRule | Where-Object { $_.Direction -eq 'Inbound' -and $_.Action -eq 'Block' -and $_.Enabled -eq 'True' } | ForEach-Object { $_.DisplayName })
$cat = @(Get-NetIPAddress -IPAddress $env:PW_FW_IP | Get-NetConnectionProfile | ForEach-Object { [string]$_.NetworkCategory })
if ($cat.Count -eq 0) { $cat = @(Get-NetConnectionProfile | ForEach-Object { [string]$_.NetworkCategory }) }
ConvertTo-Json -Compress @{ allow = $allow; block = $block; category = $cat }"""


def interpreter_programs() -> list[str]:
    """The Python executables that actually open the agent's sockets (the base interpreter, not a venv shim)."""
    base = Path(getattr(sys, "_base_executable", None) or sys.executable).resolve().parent
    return [str(base / n) for n in ("python.exe", "pythonw.exe") if (base / n).exists()]


def rule_names(port: int, programs: list[str]) -> list[str]:
    names = [f"Pocketwatch (TCP {port})"]
    for p in programs:
        exe = p.replace("/", "\\").rsplit("\\", 1)[-1]
        names += [f"Pocketwatch (TCP, {exe})", f"Pocketwatch (UDP, {exe})"]
    return names


def _as_list(value) -> list[str]:
    if value is None:
        return []
    return [value] if isinstance(value, str) else [v for v in value if isinstance(v, str)]


def parse_firewall(text: str, port: int, programs: list[str]) -> Result:
    try:
        data = json.loads(text or "")
    except ValueError:
        data = None
    if not isinstance(data, dict):
        return Result(False, "could not read the firewall rules", "pocketwatch setup")
    if _as_list(data.get("block")):
        return Result(False, "a firewall rule blocks Python (left by a dismissed Windows prompt)", "pocketwatch setup")
    missing = set(rule_names(port, programs)) - set(_as_list(data.get("allow")))
    if missing:
        return Result(False, "the firewall rules for Pocketwatch are missing", "pocketwatch setup")
    categories = _as_list(data.get("category"))
    if categories and not any(c in ("Private", "DomainAuthenticated") for c in categories):
        return Result(False, "this network is marked Public, so Windows blocks the phone", PRIVATE_HOW,
                      reason="network-public")
    return Result(True, "open on private networks")


def _ps_quote(text: str) -> str:
    return "'" + text.replace("'", "''") + "'"


# Windows PowerShell by its full path: never a powershell.exe found in the current folder or early on PATH.
POWERSHELL = os.path.join(os.environ.get("SystemRoot") or "C:\\Windows", "System32", "WindowsPowerShell", "v1.0",
                          "powershell.exe")


def inner_command(action: str, port: int, programs: list[str]) -> str:
    """The script's own text as a script block, read now, before the UAC prompt: the elevated PowerShell never
    opens a file in the owner's (writable) folders, so nothing can be swapped in between the prompt and the run."""
    progs = ",".join(_ps_quote(p) for p in programs)
    script = FIREWALL_SCRIPT.read_text(encoding="utf-8")
    return f"& {{\n{script}\n}} -Action {action} -Port {int(port)} -Programs @({progs})"


def elevated_command(action: str, port: int, programs: list[str]) -> list[str]:
    """One UAC prompt; the elevated PowerShell gets its command base64-encoded so no path is ever split."""
    encoded = base64.b64encode(inner_command(action, port, programs).encode("utf-16-le")).decode()
    outer = (f"$p = Start-Process {_ps_quote(POWERSHELL)} -Verb RunAs -Wait -PassThru -WindowStyle Hidden "
             f"-ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-EncodedCommand','{encoded}'; exit $p.ExitCode")
    return [POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", outer]


def firewall_status(port: int, programs: list[str] = None, run=run_quiet) -> Result:
    programs = interpreter_programs() if programs is None else programs
    from pocketwatch.app import lan_ip
    env = {**os.environ, "PW_FW_PROGRAMS": "|".join(programs), "PW_FW_IP": lan_ip()}
    try:
        done = run([POWERSHELL, "-NoProfile", "-NonInteractive", "-Command", STATUS_SCRIPT], timeout=60, env=env)
    except (OSError, subprocess.SubprocessError):
        return Result(False, "could not run PowerShell to read the firewall", "pocketwatch setup")
    return parse_firewall(done.stdout, port, programs)


def firewall_change(action: str, port: int, programs: list[str] = None, run=run_quiet) -> Result:
    programs = interpreter_programs() if programs is None else programs
    try:
        done = run(elevated_command(action, port, programs), timeout=180)
    except (OSError, subprocess.SubprocessError):
        return Result(False, "could not start PowerShell", "run pocketwatch setup again")
    if done.returncode != 0:
        return Result(False, "the firewall change was cancelled or failed (it needs an administrator's yes)",
                      "run pocketwatch setup again and press Yes on the Windows prompt")
    return Result(True, "firewall opened for Pocketwatch on private networks" if action == "open"
                  else "removed the Pocketwatch firewall rules")


def firewall_close(run=run_quiet) -> Result:
    """Remove the Pocketwatch rules; asks for admin only when there is something to remove."""
    try:
        count = run([POWERSHELL, "-NoProfile", "-NonInteractive", "-Command",
                     "@(Get-NetFirewallRule -DisplayName 'Pocketwatch (*' -ErrorAction SilentlyContinue).Count"],
                    timeout=30).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        count = ""
    if count == "0":
        return Result(True, "nothing to remove")
    return firewall_change("close", 8765, run=run)


class WindowsPlatform(Platform):
    name = "windows"

    def gui_session(self) -> bool:
        return session_id() not in (0, None)

    def approver(self):
        return windows_dialog if self.gui_session() else TerminalApproval()

    def autostart_install(self, cmd):
        return install_run_entry(cmd)

    def autostart_remove(self):
        return remove_run_entry()

    def autostart_status(self):
        return run_entry_status()

    def firewall_status(self, port):
        return firewall_status(port)

    def firewall_open(self, port):
        return firewall_change("open", port)


    def __init__(self):
        from pocketwatch.sensors import BatteryProbe
        self._battery = BatteryProbe()

    def battery(self):
        return self._battery()

    def wifi(self):
        from pocketwatch.sensors import probe_wifi
        return probe_wifi()

    def gpu(self):
        from pocketwatch.metrics import probe_gpu
        return probe_gpu()

    def firewall_close(self):
        return firewall_close()
