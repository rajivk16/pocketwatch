"""The slower, optional readings of Stats v3.1: Wi-Fi link, battery wear and rate, fixed drives, the effective
processor clock, and the optional sensor file written by an elevated helper.

Everything here is parsed as untrusted text and bounded like the rest of `/stats`. The probes that start a
process (netsh, PowerShell, powercfg) run on their own daemon threads (`Periodic`) on slow cadences, so the
sampler only ever copies a cached value. Nothing here needs administrator rights, and nothing elevates.
"""
import ctypes
import json
import math
import os
import re
import stat
import subprocess
import tempfile
import threading
import time
from pathlib import Path

import psutil

CREATE_NO_WINDOW = 0x08000000
WIFI_EVERY_S, WIFI_TIMEOUT_S = 10.0, 3.0
BATTERY_EVERY_S, BATTERY_TIMEOUT_S = 30.0, 8.0
DESIGN_RETRY_S, DESIGN_TIMEOUT_S = 6 * 3600.0, 15.0
DISKS_EVERY_S, MAX_DISKS = 30.0, 4
SENSORS_EVERY_S, SENSORS_FRESH_S, SENSORS_MAX_BYTES = 2.0, 15.0, 4096
OUTPUT_CAP = 16 * 1024
REPORT_CAP = 8 * 2**20
GB = 2**30


# ---------------------------------------------------------------- bounding (the same rules as agent_metrics)
def number(value, lo, hi, digits=1):
    """A real number inside [lo, hi] rounded to `digits`, else None (bools, strings, NaN and out of range)."""
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    v = float(value)
    if not math.isfinite(v) or v < lo or v > hi:
        return None
    return round(v, digits) if digits else int(round(v))


def clean_text(raw, limit: int) -> str:
    return "".join(ch for ch in str(raw or "") if ch.isprintable()).strip()[:limit].rstrip()


def run_quiet(args, timeout, encoding=None):
    """stdout of a hidden child process (capped), or None if it could not run, failed or timed out."""
    try:
        done = subprocess.run(args, capture_output=True, timeout=timeout, check=False, stdin=subprocess.DEVNULL,
                              creationflags=CREATE_NO_WINDOW if os.name == "nt" else 0)
    except (OSError, subprocess.SubprocessError, ValueError):
        return None
    if done.returncode != 0:
        return None
    return done.stdout[:OUTPUT_CAP].decode(encoding or "utf-8", errors="replace")


class Periodic:
    """Runs `probe` every `every_s` seconds on a daemon thread and keeps its last result in `value`."""

    def __init__(self, probe, every_s: float, name: str):
        self.probe, self.every_s, self.name = probe, every_s, name
        self.value = None
        self._thread = None

    def refresh(self):
        try:
            self.value = self.probe()
        except Exception:  # noqa: BLE001 - a broken probe reports nothing, it never stops the agent
            self.value = None
        return self.value

    def start(self):
        if self._thread is None:
            self._thread = threading.Thread(target=self._loop, daemon=True, name=self.name)
            self._thread.start()

    def _loop(self):
        while True:
            self.refresh()
            time.sleep(self.every_s)


# ---------------------------------------------------------------- Wi-Fi (netsh wlan show interfaces)
LINE = re.compile(r"^\s*([^:]+?)\s*:\s?(.*?)\s*$")
SIGNAL = re.compile(r"^(\d{1,3})\s*%$")
RADIO = re.compile(r"^802\.11\w{1,8}$")
BAND = re.compile(r"^(2[.,]4|5|6)\s*GHz$", re.IGNORECASE)
DECIMAL = re.compile(r"^\d{1,6}(?:[.,]\d{1,3})?$")
CHANNEL_KEYS = ("channel", "kanal", "canal", "canale", "kanaal")


def _rate(text: str):
    return number(float(text.replace(",", ".")), 0, 100000) if DECIMAL.match(text) else None


def _band_of_channel(channel: int):
    if 1 <= channel <= 14:
        return "2.4 GHz"
    if 32 <= channel <= 177:
        return "5 GHz"
    return None


def parse_wifi(output: str):
    """The connected interface of `netsh wlan show interfaces`, or None.

    Locale-robust: keys are translated, so values are recognised by shape. Signal is the only value ending in
    '%' (no Signal line means not connected); the SSID is the key 'SSID' (else the first key containing SSID
    but not BSSID); the two rates are the keys mentioning Mbps or Mbit, receive first; the radio is '802.11..'.
    """
    blocks, current = [], []
    for line in (output or "").splitlines()[:400]:
        if not line.strip():
            if current:
                blocks.append(current)
            current = []
            continue
        match = LINE.match(line)
        if match:
            current.append((match.group(1).strip(), match.group(2).strip()))
    if current:
        blocks.append(current)
    for block in blocks:
        signal = next((int(m.group(1)) for _, v in block if (m := SIGNAL.match(v))), None)
        if signal is None:
            continue
        ssid = next((v for k, v in block if k.upper() == "SSID"), None)
        if ssid is None:
            ssid = next((v for k, v in block if "SSID" in k.upper() and "BSSID" not in k.upper()), "")
        rates = [_rate(v) for k, v in block if "mbps" in k.lower() or "mbit" in k.lower()]
        radio = next((v for _, v in block if RADIO.match(v)), None)
        band = next((m.group(1).replace(",", ".") + " GHz" for _, v in block if (m := BAND.match(v))), None)
        if band is None:
            channel = next((int(v) for k, v in block if k.lower() in CHANNEL_KEYS and v.isdigit() and len(v) < 4), None)
            band = _band_of_channel(channel) if channel is not None else None
        return {"ssid": clean_text(ssid, 32), "signal_pct": min(100, signal),
                "rx_mbps": rates[0] if rates else None, "tx_mbps": rates[1] if len(rates) > 1 else None,
                "radio": radio[:16] if radio else None, "band": band}
    return None


def probe_wifi():
    if os.name != "nt":
        return None
    return parse_wifi(run_quiet(["netsh", "wlan", "show", "interfaces"], WIFI_TIMEOUT_S, encoding="oem") or "")


# ---------------------------------------------------------------- battery (WMI root/wmi, powercfg for the design)
BATTERY_SCRIPT = (
    "$ErrorActionPreference='SilentlyContinue';"
    "$f=Get-CimInstance -Namespace root/wmi -ClassName BatteryFullChargedCapacity|Select-Object -First 1;"
    "$s=Get-CimInstance -Namespace root/wmi -ClassName BatteryStatus|Select-Object -First 1;"
    "$d=Get-CimInstance -Namespace root/wmi -ClassName BatteryStaticData|Select-Object -First 1;"
    "[pscustomobject]@{full=$f.FullChargedCapacity;design=$d.DesignedCapacity;charge=$s.ChargeRate;"
    "discharge=$s.DischargeRate;mv=$s.Voltage}|ConvertTo-Json -Compress"
)
DESIGN_TAG = re.compile(r"<DesignCapacity>\s*(\d{1,9})\s*</DesignCapacity>")
MWH_MAX = 10_000_000


def parse_battery(output: str, design_fallback=None):
    """`battery_detail` from the PowerShell JSON line (full, design, charge, discharge in mW/mWh, mv), or None."""
    try:
        raw = json.loads(output or "", parse_constant=lambda _: None)
    except (ValueError, RecursionError):
        return None
    if not isinstance(raw, dict):
        return None
    full = number(raw.get("full"), 1, MWH_MAX, 0)
    design = number(raw.get("design"), 1, MWH_MAX, 0) or number(design_fallback, 1, MWH_MAX, 0)
    charge = number(raw.get("charge"), 0, 500_000, 0)
    discharge = number(raw.get("discharge"), 0, 500_000, 0)
    volts = number(raw.get("mv"), 1, 40_000, 0)
    if full is None and volts is None and charge is None and discharge is None:
        return None
    if charge:
        rate = charge / 1000
    elif discharge:
        rate = -discharge / 1000
    else:
        rate = 0.0 if charge is not None or discharge is not None else None
    health = number(full / design * 100, 0, 150) if full and design else None
    return {"health_pct": health, "full_mwh": full, "design_mwh": design,
            "rate_w": None if rate is None else round(max(-500.0, min(500.0, rate)), 2),
            "volts": None if volts is None else round(volts / 1000, 2)}


def parse_design(report: str):
    match = DESIGN_TAG.search(report or "")
    return number(int(match.group(1)), 1, MWH_MAX, 0) if match else None


def probe_design():
    """The design capacity from `powercfg /batteryreport /xml` (works without admin; ~3 s), or None."""
    with tempfile.TemporaryDirectory(prefix="lw-battery-") as folder:
        path = Path(folder) / "report.xml"
        try:
            subprocess.run(["powercfg", "/batteryreport", "/xml", "/output", str(path)], capture_output=True,
                           timeout=DESIGN_TIMEOUT_S, check=False, stdin=subprocess.DEVNULL,
                           creationflags=CREATE_NO_WINDOW if os.name == "nt" else 0)
            with open(path, "rb") as f:
                text = f.read(REPORT_CAP).decode("utf-8", errors="replace")
        except (OSError, subprocess.SubprocessError, ValueError):
            return None
    return parse_design(text)


class BatteryProbe:
    """battery_detail every 30 s; the design capacity from powercfg once (retried every 6 h when missing)."""

    def __init__(self, wmi=None, design=probe_design, has_battery=None, clock=time.monotonic):
        self.wmi = wmi or (lambda: run_quiet(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                                              BATTERY_SCRIPT], BATTERY_TIMEOUT_S))
        self.design, self._clock = design, clock
        self.has_battery = has_battery or (lambda: psutil.sensors_battery() is not None)
        self._design_value, self._design_due = None, 0.0

    def __call__(self):
        if os.name != "nt" or not self.has_battery():
            return None
        detail = parse_battery(self.wmi() or "", self._design_value)
        if detail is not None and detail["design_mwh"] is None and detail["full_mwh"] is not None:
            now = self._clock()
            if now >= self._design_due:
                self._design_due = now + DESIGN_RETRY_S
                self._design_value = self.design()
                detail = parse_battery(self.wmi() or "", self._design_value) if self._design_value else detail
        return detail


# ---------------------------------------------------------------- fixed drives
SKIP_FS = {"squashfs", "tmpfs", "devtmpfs", "overlay", "autofs", "efivarfs", "ramfs", "iso9660", "udf", "nullfs"}
SKIP_MOUNTS = ("/snap/", "/var/snap/", "/boot", "/mnt/wsl", "/run/", "/dev/", "/proc/", "/sys/", "/System/Volumes/",
               "/private/var/vm", "/usr/lib/wsl", "/var/lib/docker")
MIN_DISK_GB = 1.0


def select_disks(parts, usage_of, os_name: str = os.name) -> list:
    """Up to 4 real drives the owner would recognise: mount label, used %, free and total GB.

    Windows: fixed drives only. Elsewhere: block devices, not snaps, boot or EFI partitions, WSL plumbing, macOS
    system volumes or anything under 1 GB, and one entry per device (bind mounts and APFS siblings repeat it)."""
    out, seen = [], set()
    for part in parts:
        opts = (part.opts or "").lower()
        mount = str(part.mountpoint)
        if os_name == "nt":
            if "fixed" not in opts.split(",") or "cdrom" in opts:
                continue
        else:
            if not str(part.device).startswith("/dev/") or (part.fstype or "").lower() in SKIP_FS:
                continue
            if mount != "/" and any(mount == m.rstrip("/") or mount.startswith(m) for m in SKIP_MOUNTS):
                continue
        try:
            usage = usage_of(mount)
        except OSError:
            continue
        total = number(usage.total / GB, MIN_DISK_GB if os_name != "nt" else 0, 1e7)
        if not total:
            continue
        key = part.device if os_name == "nt" else (round(usage.total / GB), round(usage.free / GB))
        if key in seen or (os_name != "nt" and part.device in seen):
            continue
        seen.update({key, part.device})
        if os_name == "nt":
            label = clean_text(mount.rstrip("\\/") or mount, 8)
        else:
            label = "/" if mount == "/" else clean_text(mount.rstrip("/").rsplit("/", 1)[-1], 16)
        out.append({"mount": label or "/", "used_pct": number(usage.percent, 0, 100) or 0.0,
                    "free_gb": number(usage.free / GB, 0, 1e7) or 0.0, "total_gb": total})
        if len(out) >= MAX_DISKS:
            break
    return out


def fixed_disks():
    """Up to 4 fixed local drives (see `select_disks`)."""
    try:
        parts = psutil.disk_partitions(all=False)
    except OSError:
        return []
    return select_disks(parts, psutil.disk_usage)


# ---------------------------------------------------------------- effective processor clock (PDH, in process)
class PerfCounter:
    """'% Processor Performance' of all processors: the effective clock as a % of the base clock.

    psutil's cpu_freq().current on Windows is the base clock, fixed; this counter moves with turbo and throttling.
    Added by its English name, so it works on every Windows language. Reading costs microseconds."""
    PATH = r"\Processor Information(_Total)\% Processor Performance"
    PDH_FMT_DOUBLE, PDH_FMT_NOCAP100 = 0x200, 0x8000

    class _Value(ctypes.Structure):
        _fields_ = [("CStatus", ctypes.c_ulong), ("doubleValue", ctypes.c_double)]

    def __init__(self):
        self._pdh = self._query = self._counter = None
        if os.name != "nt":
            return
        try:
            pdh = ctypes.WinDLL("pdh")
            pdh.PdhOpenQueryW.argtypes = [ctypes.c_wchar_p, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)]
            pdh.PdhAddEnglishCounterW.argtypes = [ctypes.c_void_p, ctypes.c_wchar_p, ctypes.c_void_p,
                                                  ctypes.POINTER(ctypes.c_void_p)]
            pdh.PdhCollectQueryData.argtypes = [ctypes.c_void_p]
            pdh.PdhGetFormattedCounterValue.argtypes = [ctypes.c_void_p, ctypes.c_ulong, ctypes.c_void_p,
                                                        ctypes.POINTER(self._Value)]
            query, counter = ctypes.c_void_p(), ctypes.c_void_p()
            if pdh.PdhOpenQueryW(None, None, ctypes.byref(query)) != 0:
                return
            if pdh.PdhAddEnglishCounterW(query, self.PATH, None, ctypes.byref(counter)) != 0:
                return
            pdh.PdhCollectQueryData(query)
            self._pdh, self._query, self._counter = pdh, query, counter
        except (OSError, AttributeError):
            self._pdh = None

    def percent(self):
        """The % since the previous call (None until two collections exist or without the counter)."""
        if self._pdh is None:
            return None
        value = self._Value()
        if self._pdh.PdhCollectQueryData(self._query) != 0:
            return None
        if self._pdh.PdhGetFormattedCounterValue(self._counter, self.PDH_FMT_DOUBLE | self.PDH_FMT_NOCAP100,
                                                 None, ctypes.byref(value)) != 0:
            return None
        return number(value.doubleValue, 1, 400)


# ---------------------------------------------------------------- the optional sensor helper's file
SENSOR_FIELDS = {"cpu_temp_c": (-20, 150), "cpu_package_w": (0, 500), "mobo_temp_c": (-20, 120)}
SENSOR_LISTS = {"fan_rpm": (0, 20000), "disk_temp_c": (-20, 120)}


def read_sensors(path: Path, now: float):
    """("ok", sensors) | ("stale" | "invalid" | "none", None) for the helper's sensors.json.

    Strict: a regular file (not a link or folder) of at most 4 KB holding one JSON object whose `updated`
    (epoch seconds) is within 15 s of now. Every value is checked; one out of range or of the wrong type is left
    out (never clamped into a believable number)."""
    try:
        info = os.lstat(path)
    except FileNotFoundError:
        return "none", None
    except OSError:
        return "invalid", None
    if not stat.S_ISREG(info.st_mode) or info.st_size > SENSORS_MAX_BYTES:
        return "invalid", None
    try:
        with open(path, "rb") as f:
            data = f.read(SENSORS_MAX_BYTES + 1)
        if len(data) > SENSORS_MAX_BYTES:
            return "invalid", None
        raw = json.loads(data.decode("utf-8"), parse_constant=lambda _: None)
    except (OSError, ValueError, RecursionError):
        return "invalid", None
    if not isinstance(raw, dict):
        return "invalid", None
    updated = number(raw.get("updated"), 0, 1e11, 3)
    if updated is None:
        return "invalid", None
    age = now - updated
    if age < -SENSORS_FRESH_S:
        return "invalid", None
    if age > SENSORS_FRESH_S:
        return "stale", None
    sensors = {key: number(raw.get(key), lo, hi) for key, (lo, hi) in SENSOR_FIELDS.items()}
    for key, (lo, hi) in SENSOR_LISTS.items():
        items = raw.get(key)
        items = items[:16] if isinstance(items, list) else []
        sensors[key] = [v for v in (number(x, lo, hi, 0) for x in items) if v is not None][:4]
    sensors["age_s"] = max(0, int(round(age)))
    sensors["source"] = "file"
    sensors["list"] = reading_list(raw.get("list"))
    return "ok", sensors


def reading_list(items):
    """An optional list of raw readings [{"label","value","unit"}]: at most 10 valid ones, bounded."""
    out = []
    for item in items[:32] if isinstance(items, list) else []:
        if not isinstance(item, dict):
            continue
        label = clean_text(item.get("label"), 40)
        value = number(item.get("value"), -1e6, 1e6)
        if label and value is not None:
            out.append({"label": label, "value": value, "unit": clean_text(item.get("unit"), 8)})
        if len(out) >= 10:
            break
    return out
