"""Linux readings from fixtures: hwmon sensors, sysfs battery, iw / proc Wi-Fi, AMD GPU sysfs."""
import tempfile
import unittest
from collections import namedtuple
from pathlib import Path

import support  # noqa: F401

from pocketwatch.platform import linux

T = namedtuple("shwtemp", "label current high critical")
F = namedtuple("sfan", "label current")


class Hwmon(unittest.TestCase):
    def test_intel_coretemp_package(self):
        s = linux.parse_hwmon({"coretemp": [T("Package id 0", 71.0, 100, 100), T("Core 0", 69.0, 100, 100)],
                               "nvme": [T("Composite", 41.85, 80, 85)]},
                              {"thinkpad": [F("", 2650)]})
        self.assertEqual(s["cpu_temp_c"], 71.0)
        self.assertEqual(s["disk_temp_c"], [42])
        self.assertEqual(s["fan_rpm"], [2650])
        self.assertEqual(s["source"], "kernel")

    def test_amd_k10temp_prefers_tdie(self):
        s = linux.parse_hwmon({"k10temp": [T("Tctl", 80.0, None, None), T("Tdie", 70.0, None, None)]}, {})
        self.assertEqual(s["cpu_temp_c"], 70.0)

    def test_acpitz_only(self):
        s = linux.parse_hwmon({"acpitz": [T("", 45.0, None, None), T("", 52.0, None, None)]}, {})
        self.assertEqual(s["cpu_temp_c"], 52.0)

    def test_out_of_range_is_dropped_not_clamped(self):
        s = linux.parse_hwmon({"coretemp": [T("Package id 0", 400.0, None, None)]}, {"x": [F("", 2000)]})
        self.assertIsNone(s["cpu_temp_c"])
        self.assertEqual(s["fan_rpm"], [2000])

    def test_nothing_is_none(self):
        self.assertIsNone(linux.parse_hwmon({}, {}))


class Battery(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root = Path(d.name)

    def bat(self, name="BAT0", **files):
        folder = self.root / name
        folder.mkdir()
        for key, value in {"type": "Battery", **files}.items():
            (folder / key).write_text(f"{value}\n")

    def test_energy_files(self):
        self.bat(energy_full=43750000, energy_full_design=50000000, power_now=12500000, voltage_now=12600000,
                 status="Discharging")
        b = linux.read_battery(self.root)
        self.assertEqual(b, {"health_pct": 87.5, "full_mwh": 43750, "design_mwh": 50000, "rate_w": -12.5,
                             "volts": 12.6})

    def test_charge_files(self):
        self.bat(charge_full=4000000, charge_full_design=5000000, current_now=1000000, voltage_now=11400000,
                 voltage_min_design=11400000, status="Charging")
        b = linux.read_battery(self.root)
        self.assertEqual((b["health_pct"], b["full_mwh"], b["design_mwh"], b["rate_w"]), (80.0, 45600, 57000, 11.4))

    def test_peripheral_batteries_are_ignored(self):
        self.bat("hidpp_battery_0", scope="Device", energy_full=1000, energy_full_design=1000)
        self.assertIsNone(linux.read_battery(self.root))

    def test_garbage_is_none_not_an_exception(self):
        self.bat(energy_full="garbage", energy_full_design="", voltage_now="x")
        self.assertIsNone(linux.read_battery(self.root))

    def test_no_power_supply_folder(self):
        self.assertIsNone(linux.read_battery(self.root / "missing"))


IW = """Connected to aa:bb:cc:dd:ee:ff (on wlp2s0)
\tSSID: Home Net
\tfreq: 5180
\tsignal: -55 dBm
\trx bitrate: 866.7 MBit/s VHT-MCS 9 80MHz short GI VHT-NSS 2
\ttx bitrate: 650.0 MBit/s VHT-MCS 7 80MHz VHT-NSS 2
"""

PROC = """Inter-| sta-|   Quality        |   Discarded packets               | Missed | WE
 face | tus | link level noise |  nwid  crypt   frag  retry   misc | beacon | 22
wlp2s0: 0000   49.  -61.  -256        0      0      0      0     12        0
"""


class Wifi(unittest.TestCase):
    def test_iw_connected(self):
        w = linux.parse_iw_link(IW)
        self.assertEqual(w, {"ssid": "Home Net", "signal_pct": 90, "rx_mbps": 866.7, "tx_mbps": 650.0,
                             "radio": "802.11ac", "band": "5 GHz"})

    def test_iw_not_connected(self):
        self.assertIsNone(linux.parse_iw_link("Not connected.\n"))

    def test_proc_wireless(self):
        self.assertEqual(linux.read_wireless(PROC), ("wlp2s0", 70))

    def test_proc_wireless_empty(self):
        self.assertIsNone(linux.read_wireless(PROC.split("wlp2s0")[0]))


class AmdGpu(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root = Path(d.name)

    def card(self, busy="37"):
        dev = self.root / "card1" / "device"
        (dev / "hwmon" / "hwmon3").mkdir(parents=True)
        (self.root / "card1-eDP-1").mkdir()
        if busy is not None:
            (dev / "gpu_busy_percent").write_text(busy + "\n")
        (dev / "mem_info_vram_used").write_text(str(512 * 1024 * 1024))
        (dev / "mem_info_vram_total").write_text(str(2048 * 1024 * 1024))
        (dev / "hwmon" / "hwmon3" / "temp1_input").write_text("54000\n")

    def test_amd_sysfs(self):
        self.card()
        g = linux.read_amd_gpu(self.root)
        self.assertEqual((g["util"], g["mem_used_mb"], g["mem_total_mb"], g["temp_c"]), (37.0, 512, 2048, 54))
        self.assertTrue(g["name"])

    def test_missing_busy_percent(self):
        self.card(busy=None)
        self.assertIsNone(linux.read_amd_gpu(self.root))


if __name__ == "__main__":
    unittest.main()


P = namedtuple("sdiskpart", "device mountpoint fstype opts")
U = namedtuple("sdiskusage", "total used free percent")
GB = 1024 ** 3


class Disks(unittest.TestCase):
    def pick(self, parts, usage, os_name="posix"):
        from pocketwatch import sensors
        return sensors.select_disks(parts, lambda m: usage[m], os_name)

    def test_linux_skips_snaps_boot_and_wsl_mounts_and_dedupes(self):
        parts = [P("/dev/nvme0n1p2", "/", "ext4", "rw"), P("/dev/loop3", "/snap/core/1", "squashfs", "ro"),
                 P("/dev/nvme0n1p1", "/boot/efi", "vfat", "rw"), P("/dev/sdb", "/mnt/wsl", "ext4", "rw"),
                 P("/dev/nvme0n1p2", "/var/snap/x", "ext4", "rw"), P("/dev/sda1", "/media/ada/USB", "exfat", "rw"),
                 P("/dev/sdc", "/tiny", "ext4", "rw")]
        usage = {"/": U(500 * GB, 250 * GB, 250 * GB, 50.0), "/snap/core/1": U(GB, GB, 0, 100.0),
                 "/boot/efi": U(GB // 2, 0, GB // 2, 1.0), "/mnt/wsl": U(GB, 0, GB, 0.0),
                 "/var/snap/x": U(500 * GB, 250 * GB, 250 * GB, 50.0), "/media/ada/USB": U(64 * GB, 0, 64 * GB, 0.0),
                 "/tiny": U(GB // 4, 0, GB // 4, 0.0)}
        self.assertEqual([d["mount"] for d in self.pick(parts, usage)], ["/", "USB"])

    def test_macos_shows_root_not_the_system_volumes(self):
        parts = [P("/dev/disk3s1s1", "/", "apfs", "ro"), P("/dev/disk3s5", "/System/Volumes/Data", "apfs", "rw"),
                 P("/dev/disk3s6", "/System/Volumes/VM", "apfs", "rw"), P("/dev/disk5s1", "/Volumes/Backup", "apfs", "rw")]
        usage = {"/": U(994 * GB, 500 * GB, 494 * GB, 50.3), "/System/Volumes/Data": U(994 * GB, 500 * GB, 494 * GB, 50.3),
                 "/System/Volumes/VM": U(994 * GB, 2 * GB, 494 * GB, 0.4), "/Volumes/Backup": U(2000 * GB, 0, 2000 * GB, 0.0)}
        self.assertEqual([d["mount"] for d in self.pick(parts, usage)], ["/", "Backup"])
