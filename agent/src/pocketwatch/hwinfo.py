"""Sensors from HWiNFO64's "Report value in Gadget" registry key (HKCU\\Software\\HWiNFO64\\VSB).

HWiNFO runs elevated (started at sign-in by the task scripts/setup-hwinfo.ps1 registers) and writes the readings the
owner ticked as string values `Sensor<i>`, `Label<i>`, `Value<i>` ("62.0 °C") and `ValueRaw<i>` ("62.0"). The
agent only reads them, as the user, without elevating. HWiNFO leaves the last values in the registry when it
exits, so they count only while an HWiNFO64 process is running. Every string is untrusted and bounded.
"""
import math
import os
import re
import time

import psutil

KEY = r"Software\HWiNFO64\VSB"
PROCESS = "hwinfo64.exe"
READ_EVERY_S, RUNNING_EVERY_S = 2.0, 5.0
MAX_ENTRIES, MAX_VALUES, MAX_LIST = 64, 512, 10
LABEL_MAX, VALUE_MAX, UNIT_MAX = 40, 32, 8
NUMBER = re.compile(r"^\s*(-?\d{1,9}(?:[.,]\d{1,6})?)(?![\d.,])\s*([^0-9]*?)\s*$")
CPU_TEMP_PRIORITY = ("cpu package", "cpu (tctl/tdie)", "cpu die", "core max")


def clean(raw, limit: int) -> str:
    return "".join(ch for ch in str(raw or "") if ch.isprintable()).strip()[:limit].rstrip()


def to_number(text):
    match = NUMBER.match(str(text or ""))
    if not match:
        return None
    try:
        v = float(match.group(1).replace(",", "."))
    except ValueError:
        return None
    return v if math.isfinite(v) and abs(v) <= 1e6 else None


def unit_of(value_text: str) -> str:
    """The unit after the number, normalised: degrees to '°C'/'°F' (mojibake 'Â°C' tolerated), else as written."""
    match = NUMBER.match(str(value_text or ""))
    unit = clean(match.group(2) if match else "", 16).replace("Â", "")
    squashed = unit.replace(" ", "")
    if squashed[:1] in ("°", "º") or squashed.upper() in ("C", "F", "DEGC", "DEGF"):
        return "°F" if squashed.upper().endswith("F") else "°C"
    return unit[:UNIT_MAX]


def entries(values: dict):
    """[(label, number, unit)] in registry order, at most 64; temperatures in Celsius."""
    out = []
    for i in range(MAX_ENTRIES):
        label = values.get(f"Label{i}")
        if label is None:
            break
        label = clean(label, LABEL_MAX)
        shown = clean(values.get(f"Value{i}"), VALUE_MAX)
        unit = unit_of(shown)
        v = to_number(values.get(f"ValueRaw{i}"))
        if v is None:
            v = to_number(shown)
        if not label or v is None:
            continue
        if unit == "°F":
            v, unit = (v - 32) * 5 / 9, "°C"
        out.append((label, round(v, 1), unit))
    return out


def _temp(v, lo=-20, hi=150):
    return round(v, 1) if lo <= v <= hi else None


def map_entries(found):
    """The `sensors` object (source hwinfo) from parsed entries, or None if nothing was readable."""
    if not found:
        return None
    temps = [(label.lower(), v) for label, v, unit in found if unit == "°C"]
    cpu = None
    for wanted in CPU_TEMP_PRIORITY:
        cpu = next((v for label, v in temps if label == wanted or label.startswith(wanted + " ")), None)
        if cpu is not None:
            break
    if cpu is None:
        cpu = next((v for label, v in temps if "cpu" in label), None)
    power = next((v for label, v, unit in found if label.lower() == "cpu package power" and unit == "W"), None)
    fans = [int(v) for label, v, unit in found if "fan" in label.lower() and unit.upper() == "RPM" and 0 <= v <= 20000]
    disks = [int(round(v)) for label, v in temps
             if any(w in label for w in ("drive", "disk", "ssd", "nvme", "hdd")) and -20 <= v <= 120]
    mobo = next((v for label, v in temps if any(w in label for w in ("motherboard", "mainboard", "system"))), None)
    return {"cpu_temp_c": None if cpu is None else _temp(cpu),
            "cpu_package_w": None if power is None or not 0 <= power <= 500 else round(power, 1),
            "fan_rpm": fans[:4], "disk_temp_c": disks[:4],
            "mobo_temp_c": None if mobo is None else _temp(mobo, -20, 120),
            "age_s": 0, "source": "hwinfo",
            "list": [{"label": label, "value": v, "unit": unit} for label, v, unit in found[:MAX_LIST]]}


def read_registry():
    """The VSB key's string values as a dict, or None when the key does not exist (or off Windows)."""
    if os.name != "nt":
        return None
    import winreg
    try:
        key = winreg.OpenKey(winreg.HKEY_CURRENT_USER, KEY)
    except OSError:
        return None
    values = {}
    with key:
        for i in range(MAX_VALUES):
            try:
                name, data, kind = winreg.EnumValue(key, i)
            except OSError:
                break
            if kind in (winreg.REG_SZ, winreg.REG_EXPAND_SZ) and isinstance(data, str):
                values[str(name)[:32]] = data[:256]
    return values


def hwinfo_running() -> bool:
    try:
        return any((p.info["name"] or "").lower() == PROCESS for p in psutil.process_iter(["name"]))
    except psutil.Error:
        return False


class HwinfoSource:
    """("running" | "not_running" | "absent", sensors or None), re-read at most every 2 s."""

    def __init__(self, reader=read_registry, running=hwinfo_running, clock=time.monotonic):
        self.reader, self.running, self._clock = reader, running, clock
        self._due = self._running_due = 0.0
        self._is_running = False
        self._last = ("absent", None)

    def read(self):
        now = self._clock()
        if now < self._due:
            return self._last
        self._due = now + READ_EVERY_S
        try:
            values = self.reader()
        except Exception:  # noqa: BLE001 - a broken key reports nothing
            values = None
        if values is None:
            self._last = ("absent", None)
            return self._last
        if now >= self._running_due:
            self._running_due = now + RUNNING_EVERY_S
            self._is_running = bool(self.running())
        if not self._is_running:
            self._last = ("not_running", None)
        else:
            self._last = ("running", map_entries(entries(values)))
        return self._last
