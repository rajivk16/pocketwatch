"""macOS: an AppleScript dialog for approval, a LaunchAgent to start at login, battery and Wi-Fi readings.

Temperatures, fans and the GPU need admin rights on macOS (powermetrics, SMC), so they are not read; a sensor
helper can still supply them through `sensors.json`.
"""
from __future__ import annotations

import json
import os
import plistlib
import re
import shlex
import subprocess
import sys
import time
from pathlib import Path

from pocketwatch import home as state
from pocketwatch.platform.base import APPROVE, DENY, DIALOG_TITLE, TIMEOUT, Platform, Result, dialog_text, run_quiet
from pocketwatch.platform.terminal import TerminalApproval
from pocketwatch.sensors import clean_text, number

MWH_MAX = 10_000_000
BATTERY_EVERY_S, WIFI_EVERY_S = 30.0, 30.0


# ---------------------------------------------------------------- battery (ioreg AppleSmartBattery, no admin)
def _smart_battery(raw: bytes) -> dict | None:
    try:
        entries = plistlib.loads(raw)
    except Exception:  # noqa: BLE001 - truncated or not a plist
        return None
    if isinstance(entries, list) and entries and isinstance(entries[0], dict):
        return entries[0]
    return None


def _signed(value) -> int | None:
    if isinstance(value, bool) or not isinstance(value, int):
        return None
    return value - 2 ** 64 if value >= 2 ** 63 else value  # ioreg prints negative currents as unsigned


def parse_smart_battery(raw: bytes) -> dict | None:
    """`battery_detail` from `ioreg -a -rn AppleSmartBattery`. Capacities are mAh; mWh use the measured voltage."""
    b = _smart_battery(raw)
    if b is None:
        return None
    full = b.get("AppleRawMaxCapacity")
    if not isinstance(full, int) or isinstance(full, bool):
        cap = b.get("MaxCapacity")
        full = cap if isinstance(cap, int) and cap > 100 else b.get("NominalChargeCapacity")
    design = b.get("DesignCapacity")
    mv = number(b.get("Voltage"), 1, 40_000, 0)
    ma = _signed(b.get("InstantAmperage") if b.get("Amperage") is None else b.get("Amperage"))
    full = number(full, 1, 100_000, 0)
    design = number(design, 1, 100_000, 0)
    if full is None and mv is None:
        return None
    rate = None if ma is None or mv is None else round(max(-500.0, min(500.0, ma * mv / 1_000_000)), 2)
    return {"health_pct": number(full / design * 100, 0, 150) if full and design else None,
            "full_mwh": number(full * mv / 1000, 1, MWH_MAX, 0) if full and mv else None,
            "design_mwh": number(design * mv / 1000, 1, MWH_MAX, 0) if design and mv else None,
            "rate_w": rate, "volts": round(mv / 1000, 2) if mv else None}


def battery_temp_c(raw: bytes) -> float | None:
    b = _smart_battery(raw)
    t = None if b is None else b.get("Temperature")
    if isinstance(t, bool) or not isinstance(t, (int, float)):
        return None  # no reading is no reading, never 0 °C
    return number(t / 100, -20, 100)


def battery_sensors(raw: bytes) -> dict | None:
    """The sensors object macOS can fill without admin: the battery temperature, as a labelled reading."""
    temp = battery_temp_c(raw)
    if temp is None:
        return None
    return {"cpu_temp_c": None, "cpu_package_w": None, "mobo_temp_c": None, "fan_rpm": [], "disk_temp_c": [],
            "age_s": 0, "source": "macos", "list": [{"label": "Battery", "value": temp, "unit": "°C"}]}


# ---------------------------------------------------------------- Wi-Fi (system_profiler, slow: every 30 s)
DBM = re.compile(r"(-\d+)\s*dBm")


def parse_airport(text: str) -> dict | None:
    try:
        data = json.loads(text or "")
        ifaces = data["SPAirPortDataType"][0]["spairport_airport_interfaces"]
    except (ValueError, KeyError, IndexError, TypeError):
        return None
    for iface in ifaces if isinstance(ifaces, list) else []:
        net = iface.get("spairport_current_network_information") if isinstance(iface, dict) else None
        if not isinstance(net, dict):
            continue
        m = DBM.search(str(net.get("spairport_signal_noise", "")))
        if not m:
            continue
        ssid = str(net.get("_name", ""))
        channel = str(net.get("spairport_network_channel", ""))
        band = "2.4 GHz" if "2GHz" in channel else "5 GHz" if "5GHz" in channel else "6 GHz" if "6GHz" in channel else None
        rate = net.get("spairport_network_rate")
        mode = str(net.get("spairport_network_phymode", ""))
        return {"ssid": "" if ssid.startswith("<") else clean_text(ssid, 32),
                "signal_pct": max(0, min(100, 2 * (int(m.group(1)) + 100))),
                "rx_mbps": None, "tx_mbps": number(float(rate), 0, 100_000) if isinstance(rate, (int, float)) else None,
                "radio": mode[:16] if mode.startswith("802.11") else None, "band": band}
    return None

# The text arrives as an argument, so a device name can never become script source.
DIALOG_SCRIPT = """on run argv
  set r to display dialog (item 1 of argv) with title (item 2 of argv) buttons {"Deny", "Allow"} \
default button "Deny" with icon caution giving up after ((item 3 of argv) as integer)
  if gave up of r then return "timeout"
  return button returned of r
end run"""


def dialog_approver(run=run_quiet, fallback=None, clock=time.monotonic):
    fallback = fallback or TerminalApproval()

    def approve(name: str, code: str, timeout_s: float) -> str:
        start = clock()
        args = ["osascript", "-e", DIALOG_SCRIPT, dialog_text(name, code), DIALOG_TITLE, str(int(timeout_s))]
        try:
            done = run(args, timeout=timeout_s + 5)
        except Exception:  # noqa: BLE001 - osascript missing or hung: ask in the terminal instead
            return fallback(name, code, max(0.0, timeout_s - (clock() - start)))
        if done.returncode != 0:  # no window server (SSH session) or the dialog was refused
            return fallback(name, code, max(0.0, timeout_s - (clock() - start)))
        answer = (done.stdout or "").strip()
        return {"Allow": APPROVE, "timeout": TIMEOUT}.get(answer, DENY)

    return approve


LABEL = "io.github.rajivk16.pocketwatch"


def plist_path(home: Path) -> Path:
    return home / "Library" / "LaunchAgents" / f"{LABEL}.plist"


def launch_agent(cmd: list[str]) -> bytes:
    log = str(state.state_file("agent.log"))
    return plistlib.dumps({
        "Label": LABEL, "ProgramArguments": list(cmd), "RunAtLoad": True,
        "KeepAlive": {"SuccessfulExit": False},  # restart after a crash, not after a clean exit
        "ProcessType": "Interactive", "StandardOutPath": log, "StandardErrorPath": log,
    })


def install_launch_agent(cmd: list[str], home: Path = None, run=run_quiet, uid: int = None) -> Result:
    home = home or Path.home()
    uid = os.getuid() if uid is None else uid
    path, body = plist_path(home), launch_agent(cmd)
    if path.exists() and path.read_bytes() == body:
        return Result(True, "already starts at login")
    path.parent.mkdir(parents=True, exist_ok=True)
    run(["launchctl", "bootout", f"gui/{uid}/{LABEL}"], timeout=10)  # an older entry, if any
    path.write_bytes(body)
    done = run(["launchctl", "bootstrap", f"gui/{uid}", str(path)], timeout=10)
    if done.returncode != 0:
        return Result(False, f"launchctl refused the login entry: {(done.stderr or '').strip()[:200]}",
                      f"launchctl bootstrap gui/{uid} {path}")
    return Result(True, "starts when you log in (LaunchAgent), running now")


def remove_launch_agent(home: Path = None, run=run_quiet, uid: int = None) -> Result:
    home = home or Path.home()
    uid = os.getuid() if uid is None else uid
    path = plist_path(home)
    if not path.exists():
        return Result(True, "nothing to remove")
    run(["launchctl", "bootout", f"gui/{uid}/{LABEL}"], timeout=10)
    path.unlink(missing_ok=True)
    return Result(True, "removed the LaunchAgent")


def launch_agent_status(home: Path = None, run=run_quiet, uid: int = None) -> Result:
    home = home or Path.home()
    uid = os.getuid() if uid is None else uid
    if not plist_path(home).exists():
        return Result(False, "does not start at login", "pocketwatch setup")
    loaded = run(["launchctl", "print", f"gui/{uid}/{LABEL}"], timeout=10).returncode == 0
    return Result(loaded, "LaunchAgent installed" + ("" if loaded else " but not loaded"),
                  None if loaded else "pocketwatch setup")


SOCKETFILTERFW = "/usr/libexec/ApplicationFirewall/socketfilterfw"


def parse_socketfilterfw(out: str, python: str = None) -> Result:
    """`socketfilterfw --getglobalstate` output. macOS asks the user itself the first time a program listens,
    so an enabled firewall is fine as long as they click Allow; the fix line pre-approves it instead."""
    python = shlex.quote(python or os.path.realpath(sys.executable))
    text = (out or "").lower()
    fix = f"sudo {SOCKETFILTERFW} --add {python} && sudo {SOCKETFILTERFW} --unblockapp {python}"
    if "disabled" in text or "state = 0" in text:
        return Result(True, "the macOS firewall is off")
    if "enabled" in text or "state = 1" in text or "state = 2" in text:
        return Result(True, "the macOS firewall is on: the first time Pocketwatch starts, macOS asks whether to "
                            "accept incoming connections; click Allow", fix)
    return Result(False, "could not read the macOS firewall state", fix)


def firewall_status(run=run_quiet) -> Result:
    try:
        done = run([SOCKETFILTERFW, "--getglobalstate"], timeout=10)
    except OSError:
        return Result(False, "could not read the macOS firewall state")
    return parse_socketfilterfw(done.stdout)


class MacPlatform(Platform):
    name = "macos"

    def gui_session(self) -> bool:
        return "SSH_CONNECTION" not in os.environ

    def approver(self):
        return dialog_approver() if self.gui_session() else TerminalApproval()

    def autostart_install(self, cmd):
        return install_launch_agent(cmd)

    def autostart_remove(self):
        return remove_launch_agent()

    def autostart_status(self):
        return launch_agent_status()

    def firewall_status(self, port):
        return firewall_status()

    def firewall_open(self, port):
        return firewall_status()  # never sudo: macOS asks the user, or they run the fix line themselves

    def __init__(self, run=run_quiet, clock=time.monotonic):
        self._run, self._clock = run, clock
        self._battery_raw, self._battery_at = b"", -1e9
        self._wifi, self._wifi_at = None, -1e9

    def _ioreg(self) -> bytes:
        now = self._clock()
        if now - self._battery_at >= BATTERY_EVERY_S:
            self._battery_at = now
            try:
                done = subprocess.run(["ioreg", "-a", "-rn", "AppleSmartBattery"], capture_output=True, timeout=10,
                                      check=False)
                self._battery_raw = done.stdout if done.returncode == 0 else b""
            except (OSError, subprocess.SubprocessError):
                self._battery_raw = b""
        return self._battery_raw

    def battery(self):
        return parse_smart_battery(self._ioreg())

    def sensors(self):
        return battery_sensors(self._ioreg())

    def wifi(self):
        now = self._clock()
        if now - self._wifi_at >= WIFI_EVERY_S:
            self._wifi_at = now
            try:
                self._wifi = parse_airport(self._run(["system_profiler", "SPAirPortDataType", "-json"], timeout=20).stdout)
            except (OSError, subprocess.SubprocessError):
                self._wifi = None
        return self._wifi
