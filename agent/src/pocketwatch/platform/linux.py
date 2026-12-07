"""Linux: zenity or kdialog for approval (terminal otherwise), systemd user unit or XDG autostart, kernel
sensors, battery from sysfs, Wi-Fi, NVIDIA and AMD GPUs."""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import time
from pathlib import Path

from pocketwatch.platform.base import APPROVE, DENY, DIALOG_TITLE, TIMEOUT, Platform, Result, dialog_text, run_quiet
from pocketwatch.platform.terminal import TerminalApproval
from pocketwatch.sensors import SENSOR_FIELDS, SENSOR_LISTS, clean_text, number

SESSION_VARS = ("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY", "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS")
MWH_MAX = 10_000_000


# ---------------------------------------------------------------- sensors (psutil's hwmon view)
def parse_hwmon(temps: dict, fans: dict) -> dict | None:
    """The sensors object from `psutil.sensors_temperatures()` and `sensors_fans()`, or None when empty.

    CPU: Intel coretemp "Package id 0", AMD k10temp/zenpower "Tdie" (else "Tctl", which can carry an offset),
    an ARM cpu_thermal zone, else the hottest ACPI thermal zone. Disks: NVMe "Composite" and drivetemp."""
    temps, fans = temps or {}, fans or {}

    def first(chip: str, *labels):
        for label in labels:
            for t in temps.get(chip, []):
                if (t.label or "") == label:
                    return t.current
        return None

    cpu = first("coretemp", "Package id 0")
    for chip in ("k10temp", "zenpower"):
        cpu = cpu if cpu is not None else first(chip, "Tdie", "Tctl")
    if cpu is None and temps.get("cpu_thermal"):
        cpu = temps["cpu_thermal"][0].current
    if cpu is None and temps.get("acpitz"):
        cpu = max(t.current for t in temps["acpitz"])
    disks = [t.current for t in temps.get("nvme", []) if (t.label or "") == "Composite"]
    disks += [t.current for t in temps.get("drivetemp", [])]
    rpm = [f.current for chip in fans.values() for f in chip]
    lo, hi = SENSOR_FIELDS["cpu_temp_c"]
    sensors = {"cpu_temp_c": number(cpu, lo, hi), "cpu_package_w": None, "mobo_temp_c": None,
               "fan_rpm": [v for v in (number(x, *SENSOR_LISTS["fan_rpm"], 0) for x in rpm) if v is not None][:4],
               "disk_temp_c": [v for v in (number(x, *SENSOR_LISTS["disk_temp_c"], 0) for x in disks)
                               if v is not None][:4],
               "age_s": 0, "source": "kernel", "list": []}
    if cpu is None and not rpm and not disks:
        return None
    return sensors


def probe_sensors() -> dict | None:
    import psutil
    try:
        temps = psutil.sensors_temperatures() if hasattr(psutil, "sensors_temperatures") else {}
        fans = psutil.sensors_fans() if hasattr(psutil, "sensors_fans") else {}
    except (OSError, RuntimeError):
        return None
    return parse_hwmon(temps, fans)


# ---------------------------------------------------------------- battery (sysfs power_supply)
def _int(folder: Path, name: str) -> int | None:
    try:
        return int((folder / name).read_text(encoding="ascii", errors="replace").strip())
    except (OSError, ValueError):
        return None


def _text(folder: Path, name: str) -> str:
    try:
        return (folder / name).read_text(encoding="utf-8", errors="replace").strip()
    except OSError:
        return ""


def read_battery(root: Path = Path("/sys/class/power_supply")) -> dict | None:
    """`battery_detail` from the first system battery: energy_* in µWh or charge_* in µAh (times the design
    voltage), power or current times voltage for the rate (negative while discharging)."""
    try:
        folders = sorted(p for p in root.iterdir() if p.is_dir())
    except OSError:
        return None
    for folder in folders:
        if _text(folder, "type") != "Battery" or _text(folder, "scope") == "Device":
            continue
        volts_now = _int(folder, "voltage_now")
        full, design = _int(folder, "energy_full"), _int(folder, "energy_full_design")
        if full is None and design is None:
            v_design = _int(folder, "voltage_min_design") or volts_now
            c_full, c_design = _int(folder, "charge_full"), _int(folder, "charge_full_design")
            full = c_full * v_design // 1_000_000 if c_full is not None and v_design else None
            design = c_design * v_design // 1_000_000 if c_design is not None and v_design else None
        power = _int(folder, "power_now")
        if power is None:
            current = _int(folder, "current_now")
            power = abs(current) * volts_now // 1_000_000 if current is not None and volts_now else None
        full_mwh = number(full / 1000 if full is not None else None, 1, MWH_MAX, 0)
        design_mwh = number(design / 1000 if design is not None else None, 1, MWH_MAX, 0)
        volts = number(volts_now / 1_000_000 if volts_now else None, 0.5, 40, 2)
        status = _text(folder, "status")
        rate = None
        if power is not None:
            watts = abs(power) / 1_000_000
            rate = round(-watts if status == "Discharging" else watts if status == "Charging" else 0.0, 2)
            rate = max(-500.0, min(500.0, rate))
        if full_mwh is None and volts is None and rate is None:
            return None
        health = number(full_mwh / design_mwh * 100, 0, 150) if full_mwh and design_mwh else None
        return {"health_pct": health, "full_mwh": full_mwh, "design_mwh": design_mwh, "rate_w": rate,
                "volts": volts}
    return None


# ---------------------------------------------------------------- Wi-Fi (iw, else /proc/net/wireless)
IW_FIELD = re.compile(r"^\s*(SSID|freq|signal|rx bitrate|tx bitrate):\s*(.+?)\s*$")


def _band(mhz: float | None) -> str | None:
    if mhz is None:
        return None
    return "2.4 GHz" if mhz < 3000 else "5 GHz" if mhz < 5925 else "6 GHz"


def _radio(bitrate: str) -> str | None:
    for tag, name in (("EHT-", "802.11be"), ("HE-", "802.11ax"), ("VHT-", "802.11ac"), ("MCS", "802.11n")):
        if tag in bitrate:
            return name
    return None


def _mbps(text: str | None) -> float | None:
    m = re.match(r"([\d.]+)\s*MBit/s", text or "")
    return number(float(m.group(1)), 0, 100_000) if m else None


def parse_iw_link(text: str) -> dict | None:
    """`iw dev <if> link`, in the same shape as Windows' netsh parse."""
    if not (text or "").startswith("Connected to"):
        return None
    fields = {}
    for line in text.splitlines()[:40]:
        m = IW_FIELD.match(line)
        if m:
            fields[m.group(1)] = m.group(2)
    dbm = re.match(r"(-?\d+)", fields.get("signal", ""))
    if not dbm:
        return None
    freq = re.match(r"(\d+)", fields.get("freq", ""))
    return {"ssid": clean_text(fields.get("SSID", ""), 32),
            "signal_pct": max(0, min(100, 2 * (int(dbm.group(1)) + 100))),
            "rx_mbps": _mbps(fields.get("rx bitrate")), "tx_mbps": _mbps(fields.get("tx bitrate")),
            "radio": _radio(fields.get("rx bitrate", "") + fields.get("tx bitrate", "")),
            "band": _band(float(freq.group(1)) if freq else None)}


def read_wireless(text: str) -> tuple[str, int] | None:
    """(interface, link quality %) from /proc/net/wireless (quality is out of 70 on nearly every driver)."""
    for line in (text or "").splitlines()[2:8]:
        name, _, rest = line.partition(":")
        parts = rest.split()
        if name.strip() and len(parts) >= 2:
            quality = number(float(parts[1].rstrip(".")) if re.match(r"^[\d.]+$", parts[1]) else None, 0, 100)
            if quality is not None:
                return name.strip(), max(0, min(100, round(quality / 70 * 100)))
    return None


def probe_wifi(run=run_quiet, which=shutil.which) -> dict | None:
    try:
        proc = Path("/proc/net/wireless").read_text(encoding="ascii", errors="replace")
    except OSError:
        return None
    found = read_wireless(proc)
    if found is None:
        return None
    iface, quality = found
    iw = which("iw")
    if iw:
        try:
            link = parse_iw_link(run([iw, "dev", iface, "link"], timeout=5).stdout)
        except (OSError, subprocess.SubprocessError):
            link = None
        if link:
            return link
    return {"ssid": "", "signal_pct": quality, "rx_mbps": None, "tx_mbps": None, "radio": None, "band": None}


# ---------------------------------------------------------------- GPU (NVIDIA via nvidia-smi, AMD via sysfs)
def read_amd_gpu(root: Path = Path("/sys/class/drm")) -> dict | None:
    try:
        cards = sorted(p for p in root.iterdir() if re.fullmatch(r"card\d+", p.name))
    except OSError:
        return None
    for card in cards:
        dev = card / "device"
        busy = _int(dev, "gpu_busy_percent")
        if busy is None:
            continue
        used, total = _int(dev, "mem_info_vram_used"), _int(dev, "mem_info_vram_total")
        temp = None
        for hw in sorted((dev / "hwmon").glob("hwmon*")):
            temp = _int(hw, "temp1_input")
            if temp is not None:
                break
        return {"name": clean_text(_text(dev, "product_name"), 60) or "AMD GPU",
                "util": number(float(busy), 0, 100), "mem_used_mb": (used or 0) // (1024 * 1024),
                "mem_total_mb": (total or 0) // (1024 * 1024),
                "temp_c": number(temp / 1000, 0, 150, 0) if temp is not None else None}
    return None


def probe_gpu() -> dict | None:
    from pocketwatch.metrics import probe_gpu as nvidia
    return nvidia() or read_amd_gpu()


def systemd_session_env() -> dict:
    """The graphical session's variables from the user manager (a systemd service does not inherit them)."""
    try:
        done = run_quiet(["systemctl", "--user", "show-environment"], timeout=3)
    except (OSError, subprocess.SubprocessError):
        return {}
    env = {}
    for line in (done.stdout or "").splitlines() if done.returncode == 0 else []:
        key, _, value = line.partition("=")
        if key in SESSION_VARS and value:
            env[key] = value
    return env


def _left(start: float, timeout_s: float, clock) -> float:
    return max(0.0, timeout_s - (clock() - start))


DISPLAY_FAILURE_S = 3.0  # a dialog that exits 1 this fast, with an error, never reached the screen


def zenity_approver(path: str, run=run_quiet, fallback=None, env=None, clock=time.monotonic):
    fallback = fallback or TerminalApproval()

    def approve(name: str, code: str, timeout_s: float) -> str:
        start = clock()
        args = [path, "--question", "--no-markup", f"--title={DIALOG_TITLE}", f"--text={dialog_text(name, code)}",
                "--ok-label=Allow", "--cancel-label=Deny", "--default-cancel", f"--timeout={int(timeout_s)}"]
        try:
            done = run(args, timeout=timeout_s + 5, env=env)
        except subprocess.TimeoutExpired:
            return TIMEOUT
        except (OSError, subprocess.SubprocessError):
            return fallback(name, code, _left(start, timeout_s, clock))
        if done.returncode == 1 and (done.stderr or "").strip() and clock() - start < DISPLAY_FAILURE_S:
            return fallback(name, code, _left(start, timeout_s, clock))  # could not open the display
        verdict = {0: APPROVE, 1: DENY, 5: TIMEOUT}.get(done.returncode)
        return verdict or fallback(name, code, _left(start, timeout_s, clock))

    return approve


def kdialog_approver(path: str, run=run_quiet, fallback=None, env=None, clock=time.monotonic):
    fallback = fallback or TerminalApproval()

    def approve(name: str, code: str, timeout_s: float) -> str:
        start = clock()
        args = [path, "--title", DIALOG_TITLE, "--yes-label", "Allow", "--no-label", "Deny",
                "--yesno", dialog_text(name, code)]
        try:
            done = run(args, timeout=timeout_s, env=env)
        except subprocess.TimeoutExpired:
            return TIMEOUT
        except (OSError, subprocess.SubprocessError):
            return fallback(name, code, _left(start, timeout_s, clock))
        if done.returncode == 1 and (done.stderr or "").strip() and clock() - start < DISPLAY_FAILURE_S:
            return fallback(name, code, _left(start, timeout_s, clock))
        verdict = {0: APPROVE, 1: DENY}.get(done.returncode)
        return verdict or fallback(name, code, _left(start, timeout_s, clock))

    return approve


UNIT = "pocketwatch.service"


def unit_path(home: Path) -> Path:
    return home / ".config" / "systemd" / "user" / UNIT


def desktop_path(home: Path) -> Path:
    return home / ".config" / "autostart" / "pocketwatch.desktop"


def _quote(arg: str, specials: str) -> str:
    if arg and not any(c.isspace() or c in specials for c in arg):
        return arg
    out = arg
    for c in "\\" + specials.replace("\\", ""):
        out = out.replace(c, "\\" + c)
    return f'"{out}"'


def systemd_quote(cmd: list[str]) -> str:
    """An ExecStart line: arguments with spaces or quotes in double quotes; % doubled (systemd specifiers)."""
    return " ".join(_quote(a, '"\\').replace("%", "%%") for a in cmd)


def desktop_quote(cmd: list[str]) -> str:
    """An Exec line (Desktop Entry spec): quote with double quotes, escape " ` $ and backslash."""
    return " ".join(_quote(a, '"`$\\').replace("%", "%%") for a in cmd)


def unit_text(cmd: list[str]) -> str:
    return ("[Unit]\nDescription=Pocketwatch agent (your laptop, in your pocket)\n"
            "After=network-online.target\n\n"
            f"[Service]\nExecStart={systemd_quote(cmd)}\nRestart=on-failure\nRestartSec=5\n\n"
            "[Install]\nWantedBy=default.target\n")


def desktop_text(cmd: list[str]) -> str:
    return ("[Desktop Entry]\nType=Application\nName=Pocketwatch\nComment=Your laptop, in your pocket\n"
            f"Exec={desktop_quote(cmd)}\nTerminal=false\nNoDisplay=true\nX-GNOME-Autostart-enabled=true\n")


def _systemctl(run, *args) -> bool:
    try:
        return run(["systemctl", "--user", *args], timeout=20).returncode == 0
    except (OSError, subprocess.SubprocessError):
        return False


def install_autostart(cmd: list[str], home: Path = None, run=run_quiet) -> Result:
    home = home or Path.home()
    if _systemctl(run, "show-environment"):  # a user service manager is running
        path, body = unit_path(home), unit_text(cmd)
        if path.exists() and path.read_text(encoding="utf-8") == body and _systemctl(run, "is-enabled", UNIT):
            return Result(True, "already starts at login")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")
        if _systemctl(run, "daemon-reload") and _systemctl(run, "enable", "--now", UNIT):
            return Result(True, "starts when you log in (systemd user service), running now")
        path.unlink(missing_ok=True)
    path, body = desktop_path(home), desktop_text(cmd)
    if path.exists() and path.read_text(encoding="utf-8") == body:
        return Result(True, "already starts at login")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding="utf-8")
    return Result(True, "starts when you log in to the desktop (XDG autostart)")


def remove_autostart(home: Path = None, run=run_quiet) -> Result:
    home = home or Path.home()
    removed = []
    if unit_path(home).exists():
        _systemctl(run, "disable", "--now", UNIT)
        unit_path(home).unlink(missing_ok=True)
        _systemctl(run, "daemon-reload")
        removed.append("systemd user service")
    if desktop_path(home).exists():
        desktop_path(home).unlink(missing_ok=True)
        removed.append("desktop autostart entry")
    return Result(True, ("removed the " + " and the ".join(removed)) if removed else "nothing to remove")


def autostart_status(home: Path = None, run=run_quiet) -> Result:
    home = home or Path.home()
    if unit_path(home).exists():
        enabled = _systemctl(run, "is-enabled", UNIT)
        return Result(enabled, "systemd user service " + ("enabled" if enabled else "installed but disabled"),
                      None if enabled else "pocketwatch setup")
    if desktop_path(home).exists():
        return Result(True, "desktop autostart entry")
    return Result(False, "does not start at login", "pocketwatch setup")


def firewall_status(port: int, etc: Path = Path("/etc"), run=run_quiet) -> Result:
    """ufw (enabled in /etc/ufw/ufw.conf, which any user can read) or firewalld (active means enforcing).
    The agent never runs sudo; it hands over the exact command instead."""
    def active(service: str) -> bool:
        try:
            return run(["systemctl", "is-active", service], timeout=5).returncode == 0
        except (OSError, subprocess.SubprocessError):
            return False

    try:
        ufw_on = "ENABLED=yes" in (etc / "ufw" / "ufw.conf").read_text(encoding="utf-8", errors="replace")
    except OSError:
        ufw_on = False
    # Without root the rules cannot be read, so this is advice, never a failure that could not clear.
    if ufw_on and active("ufw"):
        return Result(True, "ufw is on: if the phone cannot connect, allow the port",
                      f"sudo ufw allow {port}/tcp && sudo ufw allow 5353/udp")
    if active("firewalld"):
        return Result(True, "firewalld is on: if the phone cannot connect, allow the port",
                      f"sudo firewall-cmd --permanent --add-port={port}/tcp --add-service=mdns "
                      "&& sudo firewall-cmd --reload")
    return Result(True, "no firewall active")


class LinuxPlatform(Platform):
    name = "linux"

    def __init__(self, session_env=systemd_session_env, which=shutil.which):
        self._session_env, self._which = session_env, which

    def _display_env(self) -> dict:
        here = {k: os.environ[k] for k in SESSION_VARS if os.environ.get(k)}
        if here.get("DISPLAY") or here.get("WAYLAND_DISPLAY"):
            return here
        return {**self._session_env(), **here}

    def gui_session(self) -> bool:
        env = self._display_env()
        return bool(env.get("DISPLAY") or env.get("WAYLAND_DISPLAY"))

    def approver(self):
        if not self.gui_session():
            return TerminalApproval()
        env = {**os.environ, **self._display_env()}
        zenity, kdialog = self._which("zenity"), self._which("kdialog")
        if zenity:
            return zenity_approver(zenity, env=env)
        if kdialog:
            return kdialog_approver(kdialog, env=env)
        return TerminalApproval()

    def autostart_install(self, cmd):
        return install_autostart(cmd)

    def autostart_remove(self):
        return remove_autostart()

    def autostart_status(self):
        return autostart_status()

    def firewall_status(self, port):
        return firewall_status(port)

    def firewall_open(self, port):
        return firewall_status(port)  # never sudo: the result carries the command to run

    def battery(self):
        return read_battery()

    def wifi(self):
        return probe_wifi()

    def sensors(self):
        return probe_sensors()

    def gpu(self):
        return probe_gpu()
