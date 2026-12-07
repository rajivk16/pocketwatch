"""Stats v2: bounding helpers, process aggregation, GPU parsing, Claude sessions, and the sampler itself."""
import json
import math
import os
import socket
import tempfile
import time
import unittest
from collections import namedtuple
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

import support  # noqa: F401

from pocketwatch import metrics as am

NEW_KEYS = {"cores", "cpu_mhz", "swap", "disk_read_mbps", "disk_write_mbps", "net_down_kbps", "net_up_kbps", "procs",
            "battery_secs", "os", "top", "top_mem", "gpu", "claude"}
OLD_KEYS = {"host", "cpu", "ram", "ram_used_gb", "ram_total_gb", "disk", "battery", "plugged", "uptime_s", "ts",
            "claude_total", "claude_active", "top_proc"}


class Bounding(unittest.TestCase):
    def test_finite_clamps_and_rejects_non_numbers(self):
        for bad in (float("nan"), float("inf"), float("-inf"), None, "x", [], {}):
            self.assertEqual(am.finite(bad), 0.0, bad)
        self.assertEqual(am.finite(250, 0, 100), 100.0)
        self.assertEqual(am.finite(-3, 0, 100), 0.0)
        self.assertEqual(am.finite(12.3456, digits=2), 12.35)
        self.assertEqual(am.finite("7.5"), 7.5)
        self.assertEqual(am.whole(float("nan")), 0)
        self.assertEqual(am.whole(2.9), 3)
        self.assertEqual(am.whole(10**30), 2**53)

    def test_clean_name(self):
        self.assertEqual(am.clean_name("chrome.exe", 24), "chrome")
        self.assertEqual(am.clean_name("Code.EXE", 24), "Code")
        self.assertEqual(am.clean_name("x" * 40 + ".exe", 24), "x" * 24)
        self.assertEqual(am.clean_name("a\x00b\x1b[31m\nc", 24), "ab[31mc")
        self.assertEqual(am.clean_name(None, 24), "")
        self.assertEqual(am.clean_name("  spaced  .exe", 24), "spaced")
        self.assertEqual(am.clean_name("foo.exe.exe", 24), "foo.exe")

    def test_rate_per_s(self):
        self.assertEqual(am.rate_per_s({"a": 100, "b": 0}, {"a": 300, "b": 50}, 2.0), 125.0)
        self.assertEqual(am.rate_per_s({"a": 500}, {"a": 100}, 1.0), 0.0)  # counter reset is not negative traffic
        self.assertEqual(am.rate_per_s({}, {"new": 10**9}, 1.0), 0.0)  # a new interface has no baseline yet
        self.assertEqual(am.rate_per_s({"a": 0}, {"a": 100}, 0.0), 0.0)
        self.assertEqual(am.rate_per_s({"a": 0}, {"a": 1000}, 1.0, scale=8 / 1000), 8.0)


class Gpu(unittest.TestCase):
    def test_parses_the_csv_line(self):
        self.assertEqual(am.parse_gpu("NVIDIA GeForce GTX 1660 Ti, 94, 2029, 6144, 88\n"),
                         {"name": "NVIDIA GeForce GTX 1660 Ti", "util": 94.0, "mem_used_mb": 2029,
                          "mem_total_mb": 6144, "temp_c": 88})

    def test_commas_in_the_name_and_missing_temperature(self):
        got = am.parse_gpu("Weird, Name, 5, 10, 20, [N/A]")
        self.assertEqual((got["name"], got["temp_c"], got["util"]), ("Weird, Name", None, 5.0))

    def test_only_the_first_gpu_and_bounded(self):
        got = am.parse_gpu("A, 400, 1, 2, 3\nB, 1, 1, 1, 1\n")
        self.assertEqual((got["name"], got["util"]), ("A", 100.0))

    def test_garbage_is_none(self):
        for bad in ("", "\n", "No devices were found", "a,b,c", "A, 1, [N/A], [N/A], 3", ", 1, 2, 3, 4"):
            self.assertIsNone(am.parse_gpu(bad), bad)

    def test_probe_is_none_without_the_tool_and_on_failures(self):
        with mock.patch.object(am, "nvidia_smi_path", return_value=None):
            self.assertIsNone(am.probe_gpu())
        with mock.patch.object(am, "nvidia_smi_path", return_value="nvidia-smi"):
            with mock.patch.object(am.subprocess, "run", side_effect=am.subprocess.TimeoutExpired("x", 1.5)):
                self.assertIsNone(am.probe_gpu())
            with mock.patch.object(am.subprocess, "run", side_effect=OSError):
                self.assertIsNone(am.probe_gpu())
            done = SimpleNamespace(returncode=9, stdout="A, 1, 1, 1, 1")
            with mock.patch.object(am.subprocess, "run", return_value=done):
                self.assertIsNone(am.probe_gpu())

    def setUp(self):
        patch = mock.patch.object(am, "_gpu_query", [0])
        patch.start()
        self.addCleanup(patch.stop)

    def test_probe_uses_the_documented_command_without_a_window_and_with_a_timeout(self):
        done = SimpleNamespace(returncode=0, stdout="A, 1, 2, 3, 4, 11.1, [N/A], 300, 2100, P8, 0x1\n")
        with mock.patch.object(am, "nvidia_smi_path", return_value="C:/x/nvidia-smi.exe"), \
                mock.patch.object(am.subprocess, "run", return_value=done) as run:
            self.assertEqual(am.probe_gpu()["name"], "A")
        args, kwargs = run.call_args
        self.assertEqual(args[0], ["C:/x/nvidia-smi.exe",
                                   "--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu,"
                                   "power.draw,power.limit,clocks.sm,clocks.max.sm,pstate,clocks_event_reasons.active",
                                   "--format=csv,noheader,nounits"])
        self.assertEqual(kwargs["timeout"], 1.5)
        if os.name == "nt":
            self.assertEqual(kwargs["creationflags"], 0x08000000)

    def test_extended_line(self):
        got = am.parse_gpu("NVIDIA GeForce GTX 1660 Ti, 0, 0, 6144, 71, 11.12, [N/A], 300, 2100, P8, "
                           "0x0000000000000001", extended=True)
        self.assertEqual(got, {"name": "NVIDIA GeForce GTX 1660 Ti", "util": 0.0, "mem_used_mb": 0,
                               "mem_total_mb": 6144, "temp_c": 71, "power_w": 11.1, "power_limit_w": None,
                               "clock_mhz": 300, "clock_max_mhz": 2100, "pstate": "P8", "throttle": ["idle"]})

    def test_extended_bounds_and_hostile_columns(self):
        got = am.parse_gpu("G, 50, 1, 2, 60, 99999, nan, -5, 1e9, Px, 0xZZ", extended=True)
        self.assertEqual((got["power_w"], got["power_limit_w"], got["clock_mhz"], got["clock_max_mhz"]),
                         (1000.0, None, 0, 10000))
        self.assertEqual((got["pstate"], got["throttle"]), (None, []))
        json.dumps(got, allow_nan=False)
        self.assertIsNone(am.parse_gpu("A, 1, 2, 3, 4", extended=True))  # too few columns for the long query

    def test_throttle_reasons(self):
        self.assertEqual(am.throttle_reasons("0x0000000000000001"), ["idle"])
        self.assertEqual(am.throttle_reasons("0x24"), ["power", "thermal"])
        self.assertEqual(am.throttle_reasons("0x0000000000000000"), [])
        self.assertEqual(am.throttle_reasons("0x1FF"), ["idle", "app", "power", "hw", "sync", "thermal",
                                                        "hw-thermal", "power-brake"])  # capped at 8
        self.assertEqual(am.throttle_reasons("0x200"), [])  # unknown bits are ignored
        for bad in ("[N/A]", "", "1", "0x" + "f" * 40, "Not Active"):
            self.assertEqual(am.throttle_reasons(bad), [], bad)

    def test_falls_back_when_the_driver_does_not_know_a_field_and_remembers(self):
        bad = SimpleNamespace(returncode=2, stdout='Field "clocks_event_reasons.active" is not a valid field to query.',
                              stderr="")
        old = SimpleNamespace(returncode=0, stdout="A, 1, 2, 3, 4\n", stderr="")
        with mock.patch.object(am, "nvidia_smi_path", return_value="nvidia-smi"), \
                mock.patch.object(am.subprocess, "run", side_effect=[bad, bad, old, old]) as run:
            self.assertEqual(am.probe_gpu()["temp_c"], 4)
            self.assertNotIn("power_w", am.probe_gpu())
        queries = [c.args[0][1] for c in run.call_args_list]
        self.assertIn("clocks_event_reasons", queries[0])
        self.assertIn("clocks_throttle_reasons", queries[1])
        self.assertEqual(queries[2], queries[3])
        self.assertEqual(queries[3], "--query-gpu=" + am.GPU_FIELDS)

    def test_other_failures_do_not_downgrade_the_query(self):
        broken = SimpleNamespace(returncode=9, stdout="NVIDIA-SMI has failed", stderr="")
        with mock.patch.object(am, "nvidia_smi_path", return_value="nvidia-smi"), \
                mock.patch.object(am.subprocess, "run", return_value=broken):
            self.assertIsNone(am.probe_gpu())
        self.assertEqual(am._gpu_query[0], 0)


class ClaudeProjects(unittest.TestCase):
    def test_project_name_guess_without_the_folder_on_disk(self):
        none = lambda letter: None  # noqa: E731
        self.assertEqual(am.project_name("D--Repos-garden-site", none), "garden-site")
        self.assertEqual(am.project_name("C--Users-Ada-Lovelace", none), "Ada-Lovelace")
        self.assertEqual(am.project_name("E--Notes", none), "Notes")
        self.assertEqual(am.project_name("D--Repos", none), "Repos")
        self.assertEqual(am.project_name("D--Work-Projects-acme-site", none), "acme-site")
        self.assertEqual(am.project_name("E--odd", none), "odd")
        self.assertEqual(am.project_name("-home-me-proj", none), "proj")
        self.assertEqual(am.project_name("C--Users-me-" + "very-long-" * 10, none), ("me-" + "very-long-" * 10)[:28])

    def test_project_name_is_exact_when_the_folder_exists(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "Repos" / "garden-site").mkdir(parents=True)
            (root / "Repos" / "garden").mkdir()
            (root / "Users" / "Ada Lovelace").mkdir(parents=True)
            (root / "Users" / "Ada Lovelace" / ".claude").mkdir()
            (root / "Users" / "Ada Lovelace" / "AppData" / "Local" / "Temp").mkdir(parents=True)
            at = lambda letter: root  # noqa: E731
            self.assertEqual(am.project_name("D--Repos-garden-site", at), "garden-site")
            self.assertEqual(am.project_name("D--Repos-garden", at), "garden")
            self.assertEqual(am.project_name("C--Users-Ada-Lovelace", at), "Ada Lovelace")
            self.assertEqual(am.project_name("C--Users-Ada-Lovelace--claude", at), ".claude")
            self.assertEqual(am.project_name("C--Users-Ada-Lovelace-AppData-Local-Temp", at), "Temp")
            self.assertEqual(am.project_name("D--Repos-gone-away", at), "gone-away")  # deleted: guessed

    def test_resolve_on_disk_backtracks(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "a-b").mkdir()  # a greedy match would stop here
            (root / "a" / "b-c").mkdir(parents=True)
            self.assertEqual(am.resolve_on_disk(root, ["a", "b", "c"]), "b-c")
            self.assertIsNone(am.resolve_on_disk(root, ["a", "x"]))
            self.assertIsNone(am.resolve_on_disk(root / "missing", ["a"]))

    def make_projects(self, now):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        root = Path(d.name)

        def transcript(folder, name, age):
            (root / folder).mkdir(exist_ok=True)
            f = root / folder / name
            f.write_text("{}")
            os.utime(f, (now - age, now - age))

        transcript("D--Repos-garden-site", "a.jsonl", 5)       # working
        transcript("D--Repos-garden-site", "b.jsonl", 3000)    # older transcript of the same project
        transcript("E--Notes", "c.jsonl", 600)                  # idle
        transcript("D--Repos-atlas", "d.jsonl", 2)               # working, newer
        transcript("C--Users-old", "e.jsonl", 13 * 3600)           # too old to list
        transcript("C--Users-notes", "readme.txt", 1)              # not a transcript
        (root / "C--Users-empty").mkdir()
        (root / "stray-file.jsonl").write_text("{}")               # a file, not a project folder
        return root

    def test_sessions_sorted_working_first_with_idle_seconds(self):
        now = time.time()
        root = self.make_projects(now)
        sessions, active = am.scan_claude(root, now, name_of=lambda e: e.split("-")[-1])
        self.assertEqual([(s["project"], s["working"]) for s in sessions],
                         [("atlas", True), ("site", True), ("Notes", False)])
        self.assertEqual([s["idle_s"] for s in sessions], [2, 5, 600])
        self.assertEqual(active, 2)

    def test_at_most_eight_sessions(self):
        now = time.time()
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        for i in range(12):
            (Path(d.name) / f"p{i}").mkdir()
            f = Path(d.name) / f"p{i}" / "s.jsonl"
            f.write_text("{}")
            os.utime(f, (now - i * 100, now - i * 100))
        sessions, _ = am.scan_claude(Path(d.name), now, name_of=str)
        self.assertEqual([s["project"] for s in sessions], [f"p{i}" for i in range(8)])

    def test_missing_folder(self):
        self.assertEqual(am.scan_claude(Path("Z:/definitely/missing"), time.time()), ([], 0))

    def test_future_timestamps_do_not_go_negative(self):
        now = time.time()
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        (Path(d.name) / "p").mkdir()
        f = Path(d.name) / "p" / "s.jsonl"
        f.write_text("{}")
        os.utime(f, (now + 500, now + 500))
        sessions, _ = am.scan_claude(Path(d.name), now, name_of=str)
        self.assertEqual(sessions, [{"project": "p", "working": True, "idle_s": 0}])

    def test_claude_cli_detection(self):
        self.assertTrue(am.is_claude_cli("claude.exe", "claude", r"C:\Users\x\.local\bin\claude.exe"))
        self.assertTrue(am.is_claude_cli("node.exe", r"node C:\x\@anthropic-ai\claude-code\cli.js", ""))
        self.assertFalse(am.is_claude_cli("claude.exe", "claude --type=renderer", r"C:\x\claude.exe"))
        self.assertFalse(am.is_claude_cli("claude.exe", "", r"C:\Program Files\WindowsApps\AnthropicClaude\claude.exe"))
        self.assertFalse(am.is_claude_cli("node.exe", "node server.js", ""))


def proc(pid, ppid, name, cpu, rss, cmdline=None, exe=""):
    mem = SimpleNamespace(rss=rss) if rss is not None else None
    info = {"pid": pid, "ppid": ppid, "name": name, "cpu_percent": cpu, "memory_info": mem}
    return SimpleNamespace(info=info, cmdline=lambda: cmdline or [], exe=lambda: exe)


class Processes(unittest.TestCase):
    def scan(self, procs, ncpu=4):
        with mock.patch.object(am.psutil, "process_iter", return_value=iter(procs)):
            return am.scan_processes(ncpu)

    def test_top_by_cpu_and_by_memory_with_clean_names(self):
        top, top_mem, busiest, claude = self.scan([
            proc(1, 0, "System Idle Process", 380.0, 0),
            proc(2, 1, "chrome.exe", 40.0, 300 * 2**20, cmdline=["chrome.exe", "--secret=hunter2"]),
            proc(3, 1, "chrome.exe", 60.0, 500 * 2**20),
            proc(4, 1, "Code.exe", 20.0, 200 * 2**20),
            proc(5, 1, "node.exe", 8.0, 900 * 2**20),
            proc(6, 1, "tiny.exe", 4.0, 10 * 2**20),
            proc(7, 1, "x" * 60 + ".exe", 0.0, 100 * 2**20),
            proc(8, 1, "denied.exe", None, None),
        ])
        self.assertEqual(top, [{"name": "chrome", "cpu": 25.0, "mem_mb": 800}, {"name": "Code", "cpu": 5.0, "mem_mb": 200},
                               {"name": "node", "cpu": 2.0, "mem_mb": 900}])
        self.assertEqual([r["name"] for r in top_mem], ["node", "chrome", "Code"])
        self.assertEqual(busiest, "chrome.exe")  # top_proc keeps its old, raw form
        self.assertEqual(claude, 0)
        self.assertNotIn("hunter2", json.dumps([top, top_mem]))

    def test_thread_and_handle_totals(self):
        a, b = proc(1, 0, "a.exe", 1.0, 2**20), proc(2, 0, "b.exe", 1.0, 2**20)
        a.info.update(num_threads=10, num_handles=300)
        b.info.update(num_threads=5, num_handles=None)  # access denied reads as None
        totals = {}
        with mock.patch.object(am.psutil, "process_iter", return_value=iter([a, b])):
            am.scan_processes(4, totals)
        self.assertEqual(totals["threads"], 15)
        self.assertEqual(totals["handles"], 300 if os.name == "nt" else None)

    def test_name_length_and_row_shape(self):
        top, top_mem, _, _ = self.scan([proc(1, 0, "y" * 80 + ".exe", 40.0, 2**20)])
        self.assertEqual(set(top[0]), {"name", "cpu", "mem_mb"})
        self.assertEqual(len(top[0]["name"]), 24)

    def test_idle_machine_lists_nothing_busy(self):
        top, _, busiest, _ = self.scan([proc(1, 0, "a.exe", 0.0, 2**20)])
        self.assertEqual((top, busiest), ([], ""))

    def test_cpu_is_normalised_and_clamped(self):
        top, _, _, _ = self.scan([proc(1, 0, "a.exe", 900.0, 2**20)], ncpu=4)
        self.assertEqual(top[0]["cpu"], 100.0)
        top, _, _, _ = self.scan([proc(1, 0, "a.exe", float("nan"), 2**20)])
        self.assertEqual(top, [])

    def test_command_lines_are_only_read_for_possible_claude_processes(self):
        other = proc(1, 0, "chrome.exe", 5.0, 2**20)
        other.cmdline = mock.Mock(side_effect=AssertionError("command line of an unrelated process read"))
        denied = proc(2, 0, "node.exe", 0.0, 2**20)
        denied.cmdline = mock.Mock(side_effect=am.psutil.AccessDenied())
        self.assertEqual(self.scan([other, denied])[3], 0)

    def test_claude_sessions_exclude_children_and_desktop(self):
        _, _, _, claude = self.scan([
            proc(10, 1, "claude.exe", 0.0, 2**20, cmdline=["claude"]),
            proc(11, 10, "claude.exe", 0.0, 2**20, cmdline=["claude", "mcp"]),       # child of a live session
            proc(12, 1, "node.exe", 0.0, 2**20, cmdline=["node", "@anthropic-ai/claude-code/cli.js"]),
            proc(13, 1, "claude.exe", 0.0, 2**20, cmdline=["claude", "--type=gpu"]),  # Electron helper
        ])
        self.assertEqual(claude, 2)


class SamplerSteps(unittest.TestCase):
    def setUp(self):  # the real probes can take seconds on a busy machine: RealMachine runs them once
        for owner, name, value in ((am, "scan_processes", ([], [], "", 0)), (am.psutil, "net_io_counters", {}),
                                   (am.psutil, "net_if_addrs", {})):
            patch = mock.patch.object(owner, name, return_value=value)
            patch.start()
            self.addCleanup(patch.stop)

    def sampler(self, **kw):
        self.projects = tempfile.TemporaryDirectory()
        self.addCleanup(self.projects.cleanup)
        kw.setdefault("gpu_probe", lambda: None)
        kw.setdefault("os_sensors", lambda: None)
        return am.Sampler(projects=Path(self.projects.name), cpu_interval=0.0, **kw)

    def test_snapshot_has_every_v2_key_with_the_right_types(self):
        s = self.sampler()
        s.step()
        s.step()
        d = s.snapshot()
        self.assertTrue((NEW_KEYS | OLD_KEYS) <= set(d), (NEW_KEYS | OLD_KEYS) - set(d))
        json.dumps(d, allow_nan=False)
        self.assertIsInstance(d["cores"], list)
        self.assertLessEqual(len(d["cores"]), 64)
        self.assertTrue(all(isinstance(c, float) and 0 <= c <= 100 for c in d["cores"]))
        for key in ("swap", "disk_read_mbps", "disk_write_mbps", "net_down_kbps", "net_up_kbps"):
            self.assertIsInstance(d[key], float)
            self.assertGreaterEqual(d[key], 0)
        self.assertIsInstance(d["procs"], int)
        self.assertGreater(d["procs"], 0)
        self.assertIsInstance(d["os"], str)
        self.assertLessEqual(len(d["top"]), 3)
        self.assertLessEqual(len(d["top_mem"]), 3)
        self.assertIsNone(d["gpu"])
        self.assertEqual((d["claude"], d["host"]), ([], socket.gethostname()))
        self.assertTrue(d["cpu_mhz"] is None or isinstance(d["cpu_mhz"], int))
        self.assertTrue(d["battery_secs"] is None or isinstance(d["battery_secs"], int))

    def test_snapshot_before_the_first_sample_is_complete_and_valid(self):
        d = self.sampler().snapshot()
        self.assertTrue((NEW_KEYS | OLD_KEYS) <= set(d))
        json.dumps(d, allow_nan=False)

    def test_hostile_psutil_values_still_give_valid_json(self):
        s = self.sampler()
        vm = SimpleNamespace(percent=float("nan"), used=float("inf"), total=-5)
        battery = SimpleNamespace(percent=float("nan"), power_plugged=None, secsleft=-2)
        with mock.patch.object(am.psutil, "cpu_percent", return_value=[float("nan"), float("inf"), -5, 250] * 40), \
                mock.patch.object(am.psutil, "virtual_memory", return_value=vm), \
                mock.patch.object(am.psutil, "swap_memory", return_value=SimpleNamespace(percent=float("inf"))), \
                mock.patch.object(am.psutil, "sensors_battery", return_value=battery), \
                mock.patch.object(am.psutil, "cpu_freq", return_value=SimpleNamespace(current=float("nan"))):
            s.step()
        d = s.snapshot()
        json.dumps(d, allow_nan=False)
        self.assertEqual(len(d["cores"]), 64)
        self.assertEqual(d["cores"][:4], [0.0, 0.0, 0.0, 100.0])
        self.assertEqual((d["cpu_mhz"], d["swap"], d["ram"], d["ram_total_gb"]), (None, 0.0, 0.0, 0.0))
        self.assertEqual((d["battery"], d["battery_secs"]), (0, None))
        self.assertTrue(all(math.isfinite(v) for v in d.values() if isinstance(v, float)))

    def test_battery_seconds(self):
        s = self.sampler()
        for secsleft, want in ((5400, 5400), (-1, None), (-2, None)):
            battery = SimpleNamespace(percent=50, power_plugged=False, secsleft=secsleft)
            with mock.patch.object(am.psutil, "sensors_battery", return_value=battery):
                s.step()
            self.assertEqual(s.snapshot()["battery_secs"], want)

    def test_throughput_comes_from_counter_deltas_and_skips_loopback(self):
        clock = [1000.0]
        s = self.sampler(clock=lambda: clock[0])
        io = namedtuple("io", "bytes_recv bytes_sent")
        disk = namedtuple("disk", "read_bytes write_bytes")
        addr = namedtuple("addr", "family address")
        nics = {"Wi-Fi": addr(socket.AF_INET, "192.168.1.5"), "Loopback Pseudo-Interface 1": addr(socket.AF_INET, "127.0.0.1")}
        counters = [{"Wi-Fi": io(0, 0), "Loopback Pseudo-Interface 1": io(0, 0)},
                    {"Wi-Fi": io(250_000, 125_000), "Loopback Pseudo-Interface 1": io(10**9, 10**9)}]
        disks = [disk(0, 0), disk(2 * 2**20, 4 * 2**20)]
        with mock.patch.object(am.psutil, "net_if_addrs", return_value={k: [v] for k, v in nics.items()}):
            for i in range(2):
                with mock.patch.object(am.psutil, "net_io_counters", return_value=counters[i]), \
                        mock.patch.object(am.psutil, "disk_io_counters", return_value=disks[i]):
                    s.step()
                clock[0] += 2.0  # two seconds between this reading and the next
        # the second step ran at t=1002: counters grew over 2 s
        d = s.snapshot()
        self.assertEqual(d["net_down_kbps"], 1000.0)   # 250 kB / 2 s = 125 kB/s = 1000 kbit/s
        self.assertEqual(d["net_up_kbps"], 500.0)
        self.assertEqual((d["disk_read_mbps"], d["disk_write_mbps"]), (1.0, 2.0))

    def test_loopback_detection_by_address_not_by_name(self):
        addr = namedtuple("addr", "family address")
        found = {"lo": [addr(socket.AF_INET, "127.0.0.1"), addr(socket.AF_INET6, "::1")],
                 "Local Area Connection": [addr(socket.AF_INET, "10.0.0.2"), addr(socket.AF_INET6, "fe80::1%12")],
                 "Mixed": [addr(socket.AF_INET, "127.0.0.1"), addr(socket.AF_INET, "10.1.1.1")]}
        with mock.patch.object(am.psutil, "net_if_addrs", return_value=found):
            self.assertEqual(am.loopback_nics(), {"lo"})

    def test_gpu_is_sampled_at_most_every_two_seconds_and_cached(self):
        clock = [500.0]
        calls = []
        gpu = {"name": "G", "util": 1.0, "mem_used_mb": 1, "mem_total_mb": 2, "temp_c": None}
        s = self.sampler(clock=lambda: clock[0], gpu_probe=lambda: calls.append(1) or gpu)
        s.step()
        clock[0] += 1.0
        s.step()
        self.assertEqual(len(calls), 1)
        self.assertEqual(s.snapshot()["gpu"], gpu)  # the cached value is served between probes
        clock[0] += 1.1
        s.step()
        self.assertEqual(len(calls), 2)

    def test_snapshot_never_runs_a_probe(self):
        def explode(*_a, **_k):
            raise AssertionError("snapshot must not probe")
        hw = SimpleNamespace(read=explode)
        s = self.sampler(gpu_probe=explode, wifi_probe=explode, battery_probe=explode, hwinfo=hw)
        s._gpu_due = float("inf")  # sampling is off: only snapshot() runs from here
        with mock.patch.object(am, "scan_processes", side_effect=explode), \
                mock.patch.object(am, "scan_claude", side_effect=explode), \
                mock.patch.object(am.agent_sensors, "read_sensors", side_effect=explode), \
                mock.patch.object(am.agent_sensors, "fixed_disks", side_effect=explode), \
                mock.patch.object(am.agent_sensors.subprocess, "run", side_effect=explode), \
                mock.patch.object(am.subprocess, "run", side_effect=explode):
            for _ in range(5):
                s.snapshot()

    def test_step_only_copies_the_background_probes(self):
        calls = []
        s = self.sampler(wifi_probe=lambda: calls.append("wifi"), battery_probe=lambda: calls.append("battery"))
        s.wifi.value = {"ssid": "Home", "signal_pct": 80, "rx_mbps": 1.0, "tx_mbps": 2.0, "radio": None, "band": None}
        s.battery.value = {"health_pct": 75.3, "full_mwh": 1, "design_mwh": 2, "rate_w": -9.5, "volts": 16.3}
        s.step()
        d = s.snapshot()
        self.assertEqual(calls, [])  # step() never runs netsh or PowerShell itself
        self.assertEqual((d["wifi"]["ssid"], d["battery_detail"]["rate_w"]), ("Home", -9.5))
        s.wifi.refresh()
        self.assertEqual(calls, ["wifi"])

    def test_new_v31_keys_are_present_and_valid(self):
        s = self.sampler(hwinfo=SimpleNamespace(read=lambda: ("absent", None)))
        s.step()
        d = s.snapshot()
        json.dumps(d, allow_nan=False)
        for key in ("cpu_mhz_max", "cpu_cores_physical", "threads", "handles", "wifi", "battery_detail", "disks",
                    "sensor_helper"):
            self.assertIn(key, d)
        self.assertNotIn("sensors", d)
        self.assertNotIn("cpu_temp_c", d)
        self.assertEqual(d["sensor_helper"], "none")
        self.assertLessEqual(len(d["disks"]), 4)

    def test_effective_clock_from_the_performance_counter(self):
        s = self.sampler(perf=SimpleNamespace(percent=lambda: 150.0))
        with mock.patch.object(am.psutil, "cpu_freq", return_value=SimpleNamespace(current=2400.0, max=2400.0)):
            s.step()
        self.assertEqual((s.snapshot()["cpu_mhz"], s.snapshot()["cpu_mhz_max"]), (3600, 2400))
        s.perf = SimpleNamespace(percent=lambda: None)
        with mock.patch.object(am.psutil, "cpu_freq", return_value=SimpleNamespace(current=2400.0, max=0.0)):
            s.step()
        self.assertEqual((s.snapshot()["cpu_mhz"], s.snapshot()["cpu_mhz_max"]), (2400, None))

    def sensors_file(self, payload):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        path = Path(d.name) / "sensors.json"
        path.write_text(json.dumps(payload))
        return path

    def test_sensor_file_feeds_sensors_and_top_level_cpu_temp(self):
        clock, wall = [0.0], [1_000_000.0]
        path = self.sensors_file({"updated": wall[0] - 3, "cpu_temp_c": 71.5, "fan_rpm": [2400]})
        s = self.sampler(sensors_path=path, clock=lambda: clock[0], wall=lambda: wall[0],
                         hwinfo=SimpleNamespace(read=lambda: ("not_running", None)))
        s.step()
        d = s.snapshot()
        self.assertEqual((d["cpu_temp_c"], d["sensors"]["source"], d["sensor_helper"], d["hwinfo"] if os.name == "nt"
                          else "not_running"), (71.5, "file", "ok", "not_running"))
        wall[0] += 60  # the helper stopped writing: the values go, the status says why
        clock[0] += 3
        s.step()
        d = s.snapshot()
        self.assertNotIn("sensors", d)
        self.assertNotIn("cpu_temp_c", d)
        self.assertEqual(d["sensor_helper"], "stale")

    @unittest.skipUnless(os.name == "nt", "HWiNFO is Windows only")
    def test_hwinfo_wins_over_the_file(self):
        path = self.sensors_file({"updated": 1000.0, "cpu_temp_c": 50})
        hw = {"cpu_temp_c": 80.0, "cpu_package_w": 30.0, "fan_rpm": [], "disk_temp_c": [], "mobo_temp_c": None,
              "age_s": 0, "source": "hwinfo", "list": []}
        s = self.sampler(sensors_path=path, wall=lambda: 1001.0, hwinfo=SimpleNamespace(read=lambda: ("running", hw)))
        s.step()
        d = s.snapshot()
        self.assertEqual((d["cpu_temp_c"], d["sensors"]["source"], d["hwinfo"], d["sensor_helper"]),
                         (80.0, "hwinfo", "running", "ok"))

    def test_os_sensors_fill_in_when_no_helper_or_hwinfo(self):
        kernel = {"cpu_temp_c": 64.0, "cpu_package_w": None, "fan_rpm": [1800], "disk_temp_c": [], "mobo_temp_c": None,
                  "age_s": 0, "source": "kernel", "list": []}
        s = self.sampler(hwinfo=SimpleNamespace(read=lambda: ("absent", None)), os_sensors=lambda: kernel)
        with mock.patch.object(am.agent_sensors, "read_sensors", return_value=("none", None)):
            s.step()
        d = s.snapshot()
        self.assertEqual((d["cpu_temp_c"], d["sensors"]["source"]), (64.0, "kernel"))

    def test_helper_file_wins_over_os_sensors(self):
        path = self.sensors_file({"updated": 1000.0, "cpu_temp_c": 50})
        s = self.sampler(sensors_path=path, wall=lambda: 1001.0, hwinfo=SimpleNamespace(read=lambda: ("absent", None)),
                         os_sensors=lambda: {"cpu_temp_c": 64.0, "source": "kernel"})
        s.step()
        self.assertEqual(s.snapshot()["sensors"]["source"], "file")

    def test_samples_feed_the_history(self):
        from pocketwatch.history import History
        h = History(clock=lambda: 1_000_020.0)
        s = self.sampler(history=h, hwinfo=SimpleNamespace(read=lambda: ("absent", None)))
        s.step()
        cpu, ram = (h.query([n], 600)["series"][n][-1] for n in ("cpu", "ram"))
        self.assertIsNotNone(cpu)
        self.assertIsNotNone(ram)

    def test_history_is_saved_every_five_minutes(self):
        clock, saves = [0.0], []
        h = SimpleNamespace(add=lambda values: None, save=lambda: saves.append(clock[0]))
        s = self.sampler(history=h, clock=lambda: clock[0], hwinfo=SimpleNamespace(read=lambda: ("absent", None)))
        for _ in range(4):
            s.step()
            clock[0] += 120
        self.assertEqual(saves, [360.0])

    def test_sensors_are_read_at_most_every_two_seconds(self):
        clock = [0.0]
        reads = []
        s = self.sampler(clock=lambda: clock[0], hwinfo=SimpleNamespace(read=lambda: reads.append(1) or ("absent", None)))
        with mock.patch.object(am.agent_sensors, "read_sensors", return_value=("none", None)) as rs:
            for _ in range(3):
                s.step()
                clock[0] += 0.5
            clock[0] += 1.0
            s.step()
        self.assertEqual(rs.call_count, 2)

    def test_heavy_scans_run_every_third_step_only(self):
        s = self.sampler()
        with mock.patch.object(am, "scan_processes", return_value=([], [], "", 0)) as scan:
            for _ in range(7):
                s.step()
        self.assertEqual(scan.call_count, 2)  # steps 1 and 4: the first step only reports machine-wide numbers

    def test_claude_active_never_exceeds_open_sessions(self):
        s = self.sampler()
        with mock.patch.object(am, "scan_processes", return_value=([], [], "", 0)), \
                mock.patch.object(am, "scan_claude", return_value=([], 4)):
            s.step()
            s.step()
        self.assertEqual(s.snapshot()["claude_active"], 0)
        with mock.patch.object(am, "scan_processes", return_value=([], [], "", 2)), \
                mock.patch.object(am, "scan_claude", return_value=([], 4)):
            for _ in range(3):
                s.step()
        self.assertEqual(s.snapshot()["claude_active"], 2)  # (scans on steps 1 and 4 only)

    def test_project_names_are_remembered(self):
        s = self.sampler()
        with mock.patch.object(am, "project_name", return_value="p") as pn:
            self.assertEqual((s._project("x"), s._project("x")), ("p", "p"))
        self.assertEqual(pn.call_count, 1)


class RealMachine(unittest.TestCase):
    def test_one_real_sample(self):
        s = am.Sampler(projects=Path(tempfile.gettempdir()) / "no-such-claude-projects", cpu_interval=0.1)
        s.step()
        d = s.snapshot()
        json.dumps(d, allow_nan=False)
        self.assertGreater(len(d["cores"]), 0)
        self.assertGreater(d["ram_total_gb"], 0)
        self.assertLessEqual(len(d["top"]), 3)
        for row in d["top"] + d["top_mem"]:
            self.assertLessEqual(len(row["name"]), 24)
            self.assertFalse(row["name"].lower().endswith(".exe"))


if __name__ == "__main__":
    unittest.main()


class SystemDrive(unittest.TestCase):
    """The headline disk figure is the drive the system runs from, not the drive the agent was started on."""

    def test_windows_uses_the_system_drive_whatever_the_working_directory(self):
        self.assertEqual("C:\\", am.system_root("nt", {"SystemDrive": "C:"}))
        self.assertEqual("D:\\", am.system_root("nt", {"SystemDrive": "D:"}))

    def test_windows_without_the_variable_falls_back_to_c(self):
        self.assertEqual("C:\\", am.system_root("nt", {}))
        self.assertEqual("C:\\", am.system_root("nt", {"SystemDrive": "not a drive"}))

    def test_posix_is_the_root(self):
        self.assertEqual("/", am.system_root("posix", {"SystemDrive": "C:"}))
