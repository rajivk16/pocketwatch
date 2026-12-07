"""Everything `/stats` reports (Stats v2), sampled in one background thread.

A request never probes anything: `Sampler.snapshot()` copies the last sample. All the slow work (process
table, nvidia-smi, the Claude transcript folders) happens in `Sampler.step()`, once a second, with the heavier
probes on a slower cadence. Every value is bounded and finite so the JSON is always valid.
Stats v3.1 adds the GPU's power, clocks and throttle reasons (same nvidia-smi call), thread and handle totals,
and the readings of `agent_sensors` (Wi-Fi and battery on their own threads, drives, the effective clock) and
`agent_hwinfo` / the helper's sensors.json (read at most every 2 s).
"""
import functools
import math
import os
import platform
import re
import shutil
import socket
import subprocess
import threading
import time
from pathlib import Path

import psutil

from pocketwatch import home as agent_home
from pocketwatch import hwinfo as agent_hwinfo
from pocketwatch import sensors as agent_sensors

ACTIVE_WINDOW_S = 20           # a Claude Code session is "working" if its transcript changed this recently
SESSION_WINDOW_S = 12 * 3600   # transcripts untouched for longer are not listed as sessions
MAX_SESSIONS, MAX_CORES, MAX_TOP = 8, 64, 3
NAME_MAX, PROJECT_MAX = 24, 28
TOTALS_EVERY_SCANS = 10       # thread and handle totals ride along every 10th process scan (~30 s)
HEAVY_EVERY_TICKS = 3          # process table and transcripts are scanned every ~3 s (the first scan only
                               # primes the per-process cpu counters, which read 0 the first time)
GPU_EVERY_S, GPU_TIMEOUT_S = 2.0, 1.5
GPU_FIELDS = "name,utilization.gpu,memory.used,memory.total,temperature.gpu"
CREATE_NO_WINDOW = 0x08000000
IDLE_PROCESSES = ("system idle process", "idle")
MB = 2**20
# counter -> (stats field, multiplier from bytes/s, decimals)
COUNTER_FIELDS = {"read": ("disk_read_mbps", 1 / MB, 2), "write": ("disk_write_mbps", 1 / MB, 2),
                  "down": ("net_down_kbps", 8 / 1000, 1), "up": ("net_up_kbps", 8 / 1000, 1)}


# ---------------------------------------------------------------- bounding helpers
def finite(value, lo=0.0, hi=None, digits=1) -> float:
    """A float inside [lo, hi]; anything non-numeric, NaN or infinite becomes lo."""
    try:
        v = float(value)
    except (TypeError, ValueError):
        return lo
    if not math.isfinite(v):
        return lo
    v = max(lo, v) if hi is None else min(hi, max(lo, v))
    return round(v, digits)


def whole(value, lo=0, hi=2**53) -> int:
    return int(finite(value, lo, hi, 0))


def clean_name(raw, limit: int) -> str:
    """A display name: printable characters only, no '.exe', at most `limit` characters."""
    name = "".join(ch for ch in str(raw or "") if ch.isprintable()).strip()
    if name.lower().endswith(".exe"):
        name = name[:-4]
    return name[:limit].rstrip()


def rate_per_s(previous: dict, current: dict, seconds: float, scale: float = 1.0) -> float:
    """Sum over keys present in both samples of the counter growth per second (a reset counts as zero)."""
    if seconds <= 0:
        return 0.0
    grown = sum(max(0, now - previous[key]) for key, now in current.items() if key in previous)
    return grown / seconds * scale


# ---------------------------------------------------------------- Claude Code sessions
DRIVE_PREFIX = re.compile(r"^([A-Za-z])--(.+)$")
NOT_ALNUM = re.compile(r"[^A-Za-z0-9]")
CONTAINER_FOLDERS = frozenset({"users", "websites", "projects", "project", "documents", "desktop", "repos",
                               "repo", "src", "source", "dev", "code", "work", "github", "git", "apps"})


def drive_root(letter: str):
    return Path(f"{letter}:\\") if os.name == "nt" else None


def resolve_on_disk(folder: Path, tokens: list):
    """Rebuild the real last folder name by matching sub-folders whose encoding equals the next tokens."""
    try:
        names = [e.name for e in os.scandir(folder) if e.is_dir()]
    except OSError:
        return None
    candidates = []
    for name in names:
        encoded = NOT_ALNUM.sub("-", name).split("-")
        if tokens[:len(encoded)] == encoded:
            candidates.append((len(encoded), name))
    for size, name in sorted(candidates, reverse=True):
        if size == len(tokens):
            return name
        deeper = resolve_on_disk(folder / name, tokens[size:])
        if deeper:
            return deeper
    return None


def project_name(encoded: str, root_of=drive_root) -> str:
    """The project (last folder) of a ~/.claude/projects folder name.

    Claude Code encodes a path by turning every character that is not a letter or digit into '-', so
    'D:\\Repos\\garden-site' becomes 'D--Repos-garden-site' and a '-' in a folder name cannot be told
    from a separator. Two steps:
      1. If the folder still exists, walk the disk from the drive root matching real folder names against
         the encoded tokens; the last one is exact ('garden-site', 'Ada Lovelace').
      2. Otherwise guess: drop everything up to the last common container folder (Users, Repos, Projects,
         ...) and keep the rest joined by '-'; with no container, keep the last token.
    """
    match = DRIVE_PREFIX.match(encoded)
    if not match:
        return clean_name(encoded.strip("-").rsplit("-", 1)[-1], PROJECT_MAX)
    letter, rest = match.groups()
    tokens = rest.split("-")
    root = root_of(letter)
    exact = resolve_on_disk(root, tokens) if root is not None else None
    if exact:
        return clean_name(exact, PROJECT_MAX)
    last_container = max((i for i, t in enumerate(tokens) if t.lower() in CONTAINER_FOLDERS), default=-1)
    tail = tokens[last_container + 1:] or tokens[-1:]
    return clean_name("-".join(tail), PROJECT_MAX)


def scan_claude(projects: Path, now: float, name_of=project_name):
    """([{"project","working","idle_s"}] working first, max 8; count of transcripts changed in the last 20 s).

    One entry per project folder, from its newest transcript (*.jsonl)."""
    sessions, active = [], 0
    try:
        folders = [e for e in os.scandir(projects) if e.is_dir()]
    except OSError:
        return [], 0
    for folder in folders:
        newest = None
        try:
            for f in os.scandir(folder.path):
                if f.name.endswith(".jsonl"):
                    age = now - f.stat().st_mtime
                    active += age < ACTIVE_WINDOW_S
                    newest = age if newest is None else min(newest, age)
        except OSError:
            continue
        if newest is not None and newest < SESSION_WINDOW_S:
            sessions.append({"project": name_of(folder.name), "working": newest < ACTIVE_WINDOW_S,
                             "idle_s": whole(newest)})
    sessions.sort(key=lambda s: (not s["working"], s["idle_s"]))
    return sessions[:MAX_SESSIONS], active


def is_claude_cli(name: str, cmdline: str, exe: str) -> bool:
    """Claude Code CLI (not Claude Desktop, which is Electron and lives under WindowsApps)."""
    name, cmdline, exe = name.lower(), cmdline.lower(), exe.lower()
    if "anthropicclaude" in exe or "windowsapps" in exe or "--type=" in cmdline:
        return False
    return name in ("claude", "claude.exe") or (
        name in ("node", "node.exe") and ("claude-code" in cmdline or "@anthropic-ai" in cmdline))


# ---------------------------------------------------------------- processes
CLAUDE_HOSTS = ("claude", "claude.exe", "node", "node.exe")


def _is_claude(p, name: str) -> bool:
    try:
        return is_claude_cli(name, " ".join(p.cmdline()), p.exe())
    except psutil.Error:
        return False


PROCESS_ATTRS = ["pid", "ppid", "name", "cpu_percent", "memory_info"]
TOTAL_ATTRS = ["num_threads"] + (["num_handles"] if os.name == "nt" else [])  # +50 % scan time: every 10th scan


def scan_processes(ncpu: int, totals: dict = None):
    """One pass over the process table: (top by cpu, top by memory, name of the busiest, Claude CLI count).

    Processes sharing a name are summed (twenty Chrome processes are one row). A command line is read only
    for processes that could be Claude Code (reading one is slow on Windows) and is never stored or sent.
    If `totals` is given it receives the machine's thread and handle counts (handles on Windows only)."""
    groups, claude, busiest = {}, [], ("", 0.0)
    threads = handles = 0
    for p in psutil.process_iter(PROCESS_ATTRS + (TOTAL_ATTRS if totals is not None else [])):
        info = p.info
        threads += info.get("num_threads") or 0
        handles += info.get("num_handles") or 0
        raw = info["name"] or ""
        if raw.lower() in CLAUDE_HOSTS and _is_claude(p, raw):
            claude.append((info["pid"], info["ppid"]))
        if raw.lower() in IDLE_PROCESSES:
            continue
        cpu = finite((info["cpu_percent"] or 0.0) / max(1, ncpu), 0.0, 100.0)
        rss = info["memory_info"].rss if info["memory_info"] else 0
        if cpu > busiest[1]:
            busiest = (raw, cpu)
        name = clean_name(raw, NAME_MAX)
        if name:
            row = groups.setdefault(name, [0.0, 0])
            row[0] += cpu
            row[1] += rss
    rows = [{"name": n, "cpu": finite(c, 0.0, 100.0), "mem_mb": whole(m / MB)} for n, (c, m) in groups.items()]
    top = sorted((r for r in rows if r["cpu"] > 0), key=lambda r: -r["cpu"])[:MAX_TOP]
    top_mem = sorted((r for r in rows if r["mem_mb"] > 0), key=lambda r: -r["mem_mb"])[:MAX_TOP]
    if totals is not None:
        totals["threads"] = whole(threads, 0, 10**8) or None
        totals["handles"] = (whole(handles, 0, 10**9) or None) if os.name == "nt" else None
    pids = {pid for pid, _ in claude}
    return top, top_mem, busiest[0], sum(1 for _, ppid in claude if ppid not in pids)


# ---------------------------------------------------------------- GPU
@functools.lru_cache(maxsize=1)
def nvidia_smi_path():
    return shutil.which("nvidia-smi")


def _number(text: str):
    try:
        return float(text)
    except ValueError:  # "[N/A]", "[Not Supported]"
        return None


GPU_EXTRA = "power.draw,power.limit,clocks.sm,clocks.max.sm,pstate,{reasons}"
# tried in order; the first one this driver accepts is remembered (older drivers only know the throttle name)
GPU_QUERIES = (GPU_FIELDS + "," + GPU_EXTRA.format(reasons="clocks_event_reasons.active"),
               GPU_FIELDS + "," + GPU_EXTRA.format(reasons="clocks_throttle_reasons.active"),
               GPU_FIELDS)
THROTTLE_BITS = ((0x1, "idle"), (0x2, "app"), (0x4, "power"), (0x8, "hw"), (0x10, "sync"), (0x20, "thermal"),
                 (0x40, "hw-thermal"), (0x80, "power-brake"), (0x100, "display"))
HEX_MASK = re.compile(r"^0x[0-9a-fA-F]{1,16}$")
PSTATE = re.compile(r"^P\d{1,2}$")
_gpu_query = [0]


def throttle_reasons(text: str) -> list:
    """Short names for the bits of nvidia-smi's clocks event (throttle) reason mask; unknown bits are ignored."""
    text = (text or "").strip()
    if not HEX_MASK.match(text):
        return []
    mask = int(text, 16)
    return [name for bit, name in THROTTLE_BITS if mask & bit][:8]


def _optional(value, lo, hi, digits):
    return None if value is None or not math.isfinite(value) else finite(value, lo, hi, digits) if digits else whole(value, lo, hi)


def parse_gpu(output: str, extended: bool = False):
    """The first line of the nvidia-smi csv as the `gpu` object, or None if it is not what we asked for.

    `extended` lines carry six more columns: power draw and limit (W), SM clock and its max (MHz), the
    performance state and the event (throttle) reason mask."""
    lines = [ln for ln in output.splitlines() if ln.strip()]
    if not lines:
        return None
    parts = [p.strip() for p in lines[0].split(",")]
    tail = 10 if extended else 4
    if len(parts) < tail + 1:
        return None
    name = clean_name(", ".join(parts[:-tail]), 60)
    util, used, total, temp = (_number(p) for p in parts[-tail:][:4])
    if not name or used is None or total is None:
        return None
    gpu = {"name": name, "util": finite(util, 0.0, 100.0), "mem_used_mb": whole(used),
           "mem_total_mb": whole(total), "temp_c": None if temp is None else whole(temp, 0, 150)}
    if extended:
        power, limit, clock, clock_max = (_number(p) for p in parts[-6:-2])
        gpu.update(power_w=_optional(power, 0.0, 1000.0, 1), power_limit_w=_optional(limit, 0.0, 1000.0, 1),
                   clock_mhz=_optional(clock, 0, 10000, 0), clock_max_mhz=_optional(clock_max, 0, 10000, 0),
                   pstate=parts[-2] if PSTATE.match(parts[-2]) else None, throttle=throttle_reasons(parts[-1]))
    return gpu


def probe_gpu():
    exe = nvidia_smi_path()
    if not exe:
        return None
    while True:
        level = _gpu_query[0]
        try:
            done = subprocess.run([exe, f"--query-gpu={GPU_QUERIES[level]}", "--format=csv,noheader,nounits"],
                                  capture_output=True, text=True, errors="replace", timeout=GPU_TIMEOUT_S,
                                  creationflags=CREATE_NO_WINDOW if os.name == "nt" else 0, check=False)
        except (OSError, subprocess.SubprocessError):
            return None
        if done.returncode == 0:
            return parse_gpu(done.stdout, extended=level < len(GPU_QUERIES) - 1)
        said = f"{done.stdout or ''} {getattr(done, 'stderr', '') or ''}".lower()
        if "field" not in said or level == len(GPU_QUERIES) - 1:
            return None
        _gpu_query[0] = level + 1  # this driver does not know a field: use the next query from now on


# ---------------------------------------------------------------- the sampler
def loopback_nics() -> set:
    """Interfaces whose every address is loopback (their name varies by OS and language)."""
    found = set()
    for nic, addrs in psutil.net_if_addrs().items():
        ips = [a.address.split("%")[0] for a in addrs if a.family in (socket.AF_INET, socket.AF_INET6)]
        if ips and all(ip.startswith("127.") or ip == "::1" for ip in ips):
            found.add(nic)
    return found


def os_string() -> str:
    return f"{platform.system()} {platform.release()} ({platform.version()})"[:40]


def system_root(os_name: str, env) -> str:
    """The root of the drive the system runs from: %SystemDrive% on Windows (not the drive the agent was started
    on, which is what abspath(os.sep) gives), "/" elsewhere."""
    if os_name != "nt":
        return "/"
    drive = str(env.get("SystemDrive", ""))
    if len(drive) == 2 and drive[0].isalpha() and drive[1] == ":":
        return drive.upper() + "\\"
    return "C:\\"


def initial_stats() -> dict:
    return {"cpu": 0.0, "cores": [], "cpu_mhz": None, "ram": 0.0, "ram_used_gb": 0.0, "ram_total_gb": 0.0,
            "swap": 0.0, "disk": None, "disk_read_mbps": 0.0, "disk_write_mbps": 0.0, "net_down_kbps": 0.0,
            "net_up_kbps": 0.0, "procs": 0, "battery": None, "plugged": None, "battery_secs": None,
            "claude_total": 0, "claude_active": 0, "top_proc": "", "top": [], "top_mem": [], "gpu": None,
            "claude": [], "cpu_mhz_max": None, "threads": None, "handles": None, "wifi": None,
            "battery_detail": None, "disks": [], "sensor_helper": "none",
            "hwinfo": "absent" if os.name == "nt" else None}


def physical_cores():
    try:
        return psutil.cpu_count(logical=False) or None
    except (OSError, NotImplementedError):
        return None


HISTORY_SAVE_EVERY_S = 300.0


class Sampler:
    """Samples once a second (`step`); netsh and PowerShell run on their own threads (`start_background`)."""

    def __init__(self, projects: Path = None, gpu_probe=None, cpu_interval: float = 1.0, clock=time.monotonic,
                 wifi_probe=None, battery_probe=None, sensors_path: Path = None, hwinfo=None, perf=None,
                 wall=time.time, os_sensors=None, history=None):
        from pocketwatch import platform
        plat = platform.current()
        self.projects = projects if projects is not None else Path.home() / ".claude" / "projects"
        self.gpu_probe, self.cpu_interval, self._clock, self._wall = gpu_probe or plat.gpu, cpu_interval, clock, wall
        self.os_sensors = os_sensors or plat.sensors
        self.history, self._history_saved_at = history, clock()
        self.ncpu = psutil.cpu_count() or 1
        self._static = {"host": socket.gethostname(), "os": os_string(), "cpu_cores_physical": physical_cores()}
        self._state = initial_stats()
        self._lock = threading.Lock()
        self._tick, self._gpu_due, self._disks_due, self._sensors_due = 0, 0.0, 0.0, 0.0
        self._last_time, self._counters_before, self._loopback = None, {}, set()
        self._names = {}
        self.wifi = agent_sensors.Periodic(wifi_probe or plat.wifi, agent_sensors.WIFI_EVERY_S, "wifi")
        self.battery = agent_sensors.Periodic(battery_probe or plat.battery,
                                              agent_sensors.BATTERY_EVERY_S, "battery")
        self.sensors_path = sensors_path if sensors_path is not None else agent_home.state_file("sensors.json")
        self.hwinfo = hwinfo if hwinfo is not None else agent_hwinfo.HwinfoSource()
        self.perf = perf

    def start_background(self):
        self.wifi.start()
        self.battery.start()

    # ------------------------------------------------------------ public
    def snapshot(self) -> dict:
        with self._lock:
            stats = dict(self._state)
        stats.update(self._static, uptime_s=whole(time.time() - psutil.boot_time()), ts=time.time())
        return stats

    def run(self):
        self.start_background()
        if self.perf is None:
            self.perf = agent_sensors.PerfCounter()
        while True:
            try:
                self.step()
            except Exception:  # noqa: BLE001 - one bad probe must not stop sampling
                time.sleep(1)

    def step(self):
        """One sample: blocks for cpu_interval (the CPU reading), then reads everything else."""
        cores = [finite(c, 0.0, 100.0) for c in psutil.cpu_percent(interval=self.cpu_interval, percpu=True)]
        now = self._clock()
        update = self._counters(now)
        update.update(self._memory_and_power())
        mhz, mhz_max = self._mhz()
        update.update(cores=cores[:MAX_CORES], cpu=finite(sum(cores) / len(cores) if cores else 0.0, 0.0, 100.0),
                      cpu_mhz=mhz, cpu_mhz_max=mhz_max, procs=len(psutil.pids()))
        if self._tick % HEAVY_EVERY_TICKS == 1:  # not on the first step: the machine-wide numbers go out first
            update.update(self._heavy())
        if now >= self._gpu_due:
            self._gpu_due = now + GPU_EVERY_S
            update["gpu"] = self.gpu_probe()
        if now >= self._disks_due:
            self._disks_due = now + agent_sensors.DISKS_EVERY_S
            update["disks"] = agent_sensors.fixed_disks()
        update.update(wifi=self.wifi.value, battery_detail=self.battery.value)
        drop = ()
        if now >= self._sensors_due:
            self._sensors_due = now + agent_sensors.SENSORS_EVERY_S
            sensors, more = self._sensors()
            update.update(more)
            if sensors is None:
                drop = ("sensors", "cpu_temp_c")
            else:
                update["sensors"] = sensors
                if sensors.get("cpu_temp_c") is not None:
                    update["cpu_temp_c"] = sensors["cpu_temp_c"]
                else:
                    drop = ("cpu_temp_c",)
        self._tick += 1
        with self._lock:
            self._state.update(update)
            for key in drop:
                self._state.pop(key, None)
            st = self._state
            gpu = st.get("gpu") or {}
            values = {"cpu": st.get("cpu"), "ram": st.get("ram"), "gpu": gpu.get("util"), "gpu_temp": gpu.get("temp_c"),
                      "cpu_temp": st.get("cpu_temp_c"), "net_down": st.get("net_down_kbps"),
                      "net_up": st.get("net_up_kbps"), "battery": st.get("battery"),
                      "disk_read": st.get("disk_read_mbps"), "disk_write": st.get("disk_write_mbps")}
        if self.history is not None:
            self.history.add(values)
            if now - self._history_saved_at >= HISTORY_SAVE_EVERY_S:
                self._history_saved_at = now
                self.history.save()

    def _sensors(self):
        """(sensors or None, {"sensor_helper", "hwinfo"}): HWiNFO while it runs, else a fresh sensors.json, else
        what the OS gives a normal user (Linux kernel sensors, the macOS battery temperature)."""
        file_status, from_file = agent_sensors.read_sensors(self.sensors_path, self._wall())
        if os.name == "nt":
            hw_status, from_hw = self.hwinfo.read()
        else:
            hw_status, from_hw = None, None
        chosen = from_hw or from_file
        if chosen is None:
            try:
                chosen = self.os_sensors()
            except Exception:  # noqa: BLE001 - a sensor source must never stop sampling
                chosen = None
        return chosen, {"sensor_helper": file_status, "hwinfo": hw_status}

    # ------------------------------------------------------------ parts of a sample
    def _counters(self, now: float) -> dict:
        """Disk and network throughput from counter growth since the previous step (non-loopback only)."""
        disk = psutil.disk_io_counters()
        if self._tick % 30 == 0:
            self._loopback = loopback_nics()
        nics = {n: c for n, c in psutil.net_io_counters(pernic=True).items() if n not in self._loopback}
        current = {"read": {"disk": disk.read_bytes if disk else 0}, "write": {"disk": disk.write_bytes if disk else 0},
                   "down": {n: c.bytes_recv for n, c in nics.items()}, "up": {n: c.bytes_sent for n, c in nics.items()}}
        seconds = 0.0 if self._last_time is None else now - self._last_time
        update = {}
        for key, (field, scale, digits) in COUNTER_FIELDS.items():
            update[field] = finite(rate_per_s(self._counters_before.get(key, {}), current[key], seconds, scale),
                                   digits=digits)
        self._last_time, self._counters_before = now, current
        return update

    def _memory_and_power(self) -> dict:
        vm = psutil.virtual_memory()
        try:
            disk = finite(psutil.disk_usage(system_root(os.name, os.environ)).percent, 0.0, 100.0)
        except OSError:
            disk = None
        battery = psutil.sensors_battery() if hasattr(psutil, "sensors_battery") else None
        secs = battery.secsleft if battery is not None and isinstance(battery.secsleft, int) else -1
        return {
            "ram": finite(vm.percent, 0.0, 100.0), "ram_used_gb": finite(vm.used / 2**30),
            "ram_total_gb": finite(vm.total / 2**30), "swap": finite(psutil.swap_memory().percent, 0.0, 100.0),
            "disk": disk,
            "battery": None if battery is None else whole(battery.percent, 0, 100),
            "plugged": None if battery is None else bool(battery.power_plugged),
            "battery_secs": secs if secs >= 0 else None,
        }

    def _mhz(self):
        """(effective MHz, base/max MHz). On Windows psutil's current clock is the base clock, so the effective
        one is the base times the '% Processor Performance' counter when it can be read (turbo goes over)."""
        try:
            freq = psutil.cpu_freq()
        except (OSError, NotImplementedError):
            return None, None
        if not freq:
            return None, None
        top = whole(getattr(freq, "max", 0), 0, 20000) or None
        perf = self.perf.percent() if self.perf is not None else None
        if top and perf:
            return whole(top * perf / 100, 0, 20000) or None, top
        return whole(freq.current, 0, 20000) or None, top

    def _heavy(self) -> dict:
        totals = {} if self._tick % (HEAVY_EVERY_TICKS * TOTALS_EVERY_SCANS) == 1 else None
        top, top_mem, busiest, total = scan_processes(self.ncpu, totals)
        sessions, active = scan_claude(self.projects, time.time(), self._project)
        return {"top": top, "top_mem": top_mem, "top_proc": busiest, "claude_total": total,
                "claude_active": min(active, total) if total else 0, "claude": sessions,
                **({} if totals is None else {"threads": totals.get("threads"), "handles": totals.get("handles")})}

    def _project(self, encoded: str) -> str:
        """project_name, remembered (the disk walk only runs once per folder)."""
        if encoded not in self._names:
            if len(self._names) > 256:
                self._names.clear()
            self._names[encoded] = project_name(encoded)
        return self._names[encoded]
