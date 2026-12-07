"""Stats v3.1 probes: Wi-Fi (netsh), battery detail (WMI + powercfg), fixed drives, the sensor helper's file."""
import json
import os
import tempfile
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

import support  # noqa: F401

from pocketwatch import sensors as s

FIXTURES = Path(__file__).resolve().parent / "fixtures"

NETSH_EN = """
There is 1 interface on the system:

    Name                   : Wi-Fi
    Description            : Intel(R) Wireless-AC 9560 160MHz
    GUID                   : 00000000-1111-2222-3333-444444444444
    Physical address       : aa:bb:cc:dd:ee:01
    Interface type         : Primary
    State                  : connected
    SSID                   : Home Net
    AP BSSID               : 90:9f:22:6a:43:c0
    Band                   : 2.4 GHz
    Channel                : 11
    Connected Akm-cipher   : [ akm = 00-0f-ac:02, cipher =  00-0f-ac:04 ]
    Network type           : Infrastructure
    Radio type             : 802.11n
    Authentication         : WPA2-Personal
    Receive rate (Mbps)    : 144.4
    Transmit rate (Mbps)   : 130
    Signal                 : 91%
    Rssi                   : -43
    Profile                : Home Net
"""

NETSH_DE = """
Es ist 1 Schnittstelle auf dem System vorhanden:

    Name                   : WLAN
    Beschreibung           : Intel(R) Wi-Fi 6 AX201 160MHz
    Physische Adresse      : aa:bb:cc:dd:ee:01
    Status                 : Verbunden
    SSID                   : Heimnetz 5G
    AP-BSSID               : 90:9f:22:6a:43:c0
    Netzwerktyp            : Infrastruktur
    Funktyp                : 802.11ax
    Authentifizierung      : WPA2-Personal
    Kanal                  : 44
    Empfangsrate (MBit/s)  : 866,7
    Übertragungsrate (MBit/s) : 780
    Signal                 : 76 %
    Profil                 : Heimnetz 5G
"""

NETSH_DISCONNECTED = """
There is 1 interface on the system:

    Name                   : Wi-Fi
    Description            : Intel(R) Wireless-AC 9560 160MHz
    State                  : disconnected
    Radio status           : Hardware On
"""


class Wifi(unittest.TestCase):
    def test_english(self):
        self.assertEqual(s.parse_wifi(NETSH_EN), {"ssid": "Home Net", "signal_pct": 91, "rx_mbps": 144.4,
                                                  "tx_mbps": 130.0, "radio": "802.11n", "band": "2.4 GHz"})

    def test_german_keys_and_decimal_comma_band_from_channel(self):
        self.assertEqual(s.parse_wifi(NETSH_DE), {"ssid": "Heimnetz 5G", "signal_pct": 76, "rx_mbps": 866.7,
                                                  "tx_mbps": 780.0, "radio": "802.11ax", "band": "5 GHz"})

    def test_localized_ssid_key_falls_back_to_contains_ssid(self):
        text = NETSH_EN.replace("    SSID                   :", "    Nom SSID               :")
        self.assertEqual(s.parse_wifi(text)["ssid"], "Home Net")

    def test_disconnected_garbage_and_empty_are_none(self):
        for bad in (NETSH_DISCONNECTED, "", None, "The Wireless AutoConfig Service (wlansvc) is not running.",
                    "\x00\x01 : %%%", "x" * 10000):
            self.assertIsNone(s.parse_wifi(bad), repr(bad)[:40])

    def test_hostile_values_are_bounded(self):
        text = NETSH_EN.replace("Home Net", "\x1b[31m" + "A" * 80).replace("91%", "250%").replace("144.4", "abc")
        got = s.parse_wifi(text)
        self.assertEqual((len(got["ssid"]), got["signal_pct"], got["rx_mbps"]), (32, 100, None))
        self.assertNotIn("\x1b", got["ssid"])
        json.dumps(got, allow_nan=False)

    def test_first_connected_interface_wins(self):
        self.assertEqual(s.parse_wifi(NETSH_DISCONNECTED + "\n" + NETSH_EN)["ssid"], "Home Net")

    def test_six_ghz_band(self):
        self.assertEqual(s.parse_wifi(NETSH_EN.replace("2.4 GHz", "6 GHz"))["band"], "6 GHz")

    @unittest.skipUnless(os.name == "nt", "netsh is Windows only")
    def test_missing_tool_timeout_and_failure_are_none(self):
        for effect in (FileNotFoundError, s.subprocess.TimeoutExpired("netsh", 3)):
            with mock.patch.object(s.subprocess, "run", side_effect=effect):
                self.assertIsNone(s.probe_wifi())
        with mock.patch.object(s.subprocess, "run", return_value=SimpleNamespace(returncode=1, stdout=b"")):
            self.assertIsNone(s.probe_wifi())

    @unittest.skipUnless(os.name == "nt", "netsh is Windows only")
    def test_probe_runs_hidden_with_a_timeout(self):
        done = SimpleNamespace(returncode=0, stdout=NETSH_EN.encode())
        with mock.patch.object(s.subprocess, "run", return_value=done) as run:
            self.assertEqual(s.probe_wifi()["signal_pct"], 91)
        args, kwargs = run.call_args
        self.assertEqual(args[0], ["netsh", "wlan", "show", "interfaces"])
        self.assertEqual((kwargs["timeout"], kwargs["creationflags"]), (3.0, 0x08000000))


class Battery(unittest.TestCase):
    def test_full_reading_discharging(self):
        got = s.parse_battery('{"full":44213,"design":58751,"charge":0,"discharge":12450,"mv":16349}')
        self.assertEqual(got, {"health_pct": 75.3, "full_mwh": 44213, "design_mwh": 58751, "rate_w": -12.45,
                               "volts": 16.35})

    def test_charging_is_positive(self):
        got = s.parse_battery('{"full":44213,"design":58751,"charge":31000,"discharge":0,"mv":16800}')
        self.assertEqual(got["rate_w"], 31.0)

    def test_design_missing_uses_the_fallback_or_none(self):
        line = '{"full":44213,"design":null,"charge":0,"discharge":0,"mv":16349}'
        self.assertEqual((s.parse_battery(line)["health_pct"], s.parse_battery(line)["rate_w"]), (None, 0.0))
        self.assertEqual(s.parse_battery(line, 58751)["health_pct"], 75.3)

    def test_no_battery_and_garbage(self):
        for bad in ('{"full":null,"design":null,"charge":null,"discharge":null,"mv":null}', "", "[]", "not json",
                    '"x"', "{" * 5000, '{"full": NaN}', "null"):
            self.assertIsNone(s.parse_battery(bad), bad[:30])

    def test_hostile_values(self):
        got = s.parse_battery('{"full":true,"design":"58751","charge":1e12,"discharge":-5,"mv":9e9}')
        self.assertIsNone(got)  # nothing believable left
        got = s.parse_battery('{"full":44213,"design":10,"charge":0,"discharge":0,"mv":12000}')
        self.assertIsNone(got["health_pct"])  # 442130 % is not a health
        json.dumps(got, allow_nan=False)

    def test_design_from_powercfg_report(self):
        report = "<BatteryReport><Batteries><Battery><DesignCapacity>58751</DesignCapacity>" \
                 "<FullChargeCapacity>44213</FullChargeCapacity></Battery></Batteries></BatteryReport>"
        self.assertEqual(s.parse_design(report), 58751)
        self.assertIsNone(s.parse_design("<DesignCapacity>x</DesignCapacity>"))
        self.assertIsNone(s.parse_design(None))

    def probe(self, wmi_lines, design=58751):
        lines = iter(wmi_lines)
        designs = []
        probe = s.BatteryProbe(wmi=lambda: next(lines), design=lambda: designs.append(1) or design,
                               has_battery=lambda: True, clock=lambda: 0.0)
        return probe, designs

    @unittest.skipUnless(os.name == "nt", "WMI is Windows only")
    def test_probe_asks_powercfg_once_for_the_design(self):
        line = '{"full":44213,"design":null,"charge":0,"discharge":9000,"mv":16000}'
        probe, designs = self.probe([line] * 6)
        self.assertEqual(probe()["health_pct"], 75.3)
        self.assertEqual(probe()["health_pct"], 75.3)
        self.assertEqual(len(designs), 1)

    @unittest.skipUnless(os.name == "nt", "WMI is Windows only")
    def test_probe_without_battery_or_powershell(self):
        probe = s.BatteryProbe(wmi=lambda: 1 / 0, has_battery=lambda: False)
        self.assertIsNone(probe())
        probe = s.BatteryProbe(wmi=lambda: None, design=lambda: None, has_battery=lambda: True)
        self.assertIsNone(probe())

    @unittest.skipUnless(os.name == "nt", "WMI is Windows only")
    def test_powershell_timeout_and_oversized_output(self):
        with mock.patch.object(s.subprocess, "run", side_effect=s.subprocess.TimeoutExpired("powershell", 8)):
            self.assertIsNone(s.BatteryProbe(design=lambda: None, has_battery=lambda: True)())
        huge = SimpleNamespace(returncode=0, stdout=b'{"full":44213,' + b'"x":1,' * 10000 + b'"mv":1}')
        with mock.patch.object(s.subprocess, "run", return_value=huge):
            self.assertIsNone(s.BatteryProbe(design=lambda: None, has_battery=lambda: True)())  # cut: not JSON

    def test_periodic_keeps_the_last_value_and_survives_errors(self):
        values = iter([{"a": 1}])
        p = s.Periodic(lambda: next(values), 30, "t")
        self.assertEqual(p.refresh(), {"a": 1})
        self.assertIsNone(p.refresh())  # StopIteration from the probe: reported as nothing


class Disks(unittest.TestCase):
    def part(self, mount, opts, device=None):
        return SimpleNamespace(device=device or mount, mountpoint=mount, fstype="NTFS", opts=opts)

    @unittest.skipUnless(os.name == "nt", "drive letters")
    def test_fixed_drives_only_max_four(self):
        parts = [self.part("C:\\", "rw,fixed"), self.part("E:\\", "rw,removable"), self.part("F:\\", "cdrom"),
                 self.part("Z:\\", "rw,remote"), self.part("D:\\", "rw,fixed"), self.part("V:\\", "rw,fixed"),
                 self.part("W:\\", "rw,fixed"), self.part("X:\\", "rw,fixed")]
        usage = SimpleNamespace(total=500 * 2**30, used=400 * 2**30, free=100 * 2**30, percent=80.0)
        with mock.patch.object(s.psutil, "disk_partitions", return_value=parts), \
                mock.patch.object(s.psutil, "disk_usage", return_value=usage):
            got = s.fixed_disks()
        self.assertEqual([d["mount"] for d in got], ["C:", "D:", "V:", "W:"])
        self.assertEqual(got[0], {"mount": "C:", "used_pct": 80.0, "free_gb": 100.0, "total_gb": 500.0})

    def test_errors_are_skipped(self):
        with mock.patch.object(s.psutil, "disk_partitions", side_effect=OSError):
            self.assertEqual(s.fixed_disks(), [])
        parts = [self.part("C:\\", "rw,fixed", "/dev/sda1")]
        with mock.patch.object(s.psutil, "disk_partitions", return_value=parts), \
                mock.patch.object(s.psutil, "disk_usage", side_effect=OSError):
            self.assertEqual(s.fixed_disks(), [])

    def test_real_drives(self):
        got = s.fixed_disks()
        self.assertLessEqual(len(got), 4)
        json.dumps(got, allow_nan=False)


class SensorFile(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.dir = Path(d.name)
        self.path = self.dir / "sensors.json"
        self.now = 1_800_000_000.0

    def write(self, payload):
        self.path.write_text(payload if isinstance(payload, str) else json.dumps(payload))
        return s.read_sensors(self.path, self.now)

    def test_the_fixture_when_fresh(self):
        raw = json.loads((FIXTURES / "sensors.json").read_text(encoding="utf-8"))
        raw["updated"] = self.now - 4
        status, got = self.write(raw)
        self.assertEqual(status, "ok")
        self.assertEqual(got, {"cpu_temp_c": 68.5, "cpu_package_w": 21.4, "mobo_temp_c": 44.0,
                               "fan_rpm": [2650, 2480], "disk_temp_c": [41], "age_s": 4, "source": "file",
                               "list": [{"label": "CPU Package", "value": 68.5, "unit": "°C"},
                                        {"label": "Fan #1", "value": 2650.0, "unit": "RPM"}]})

    def test_absent_stale_and_future(self):
        self.assertEqual(s.read_sensors(self.path, self.now), ("none", None))
        self.assertEqual(self.write({"updated": self.now - 16, "cpu_temp_c": 50}), ("stale", None))
        self.assertEqual(self.write({"updated": self.now + 60, "cpu_temp_c": 50}), ("invalid", None))
        self.assertEqual(self.write({"updated": self.now + 5, "cpu_temp_c": 50})[0], "ok")  # small clock skew

    def test_oversized_file(self):
        status, _ = self.write({"updated": self.now, "pad": "x" * 5000})
        self.assertEqual(status, "invalid")

    def test_not_an_object_or_not_json(self):
        for bad in ("[1,2]", "42", "null", "{", "", "\xff\xfe", '{"updated": "now"}', '{"updated": true}',
                    '{"updated": NaN}', "[" * 3000):
            self.assertEqual(self.write(bad), ("invalid", None), bad[:20])

    def test_hostile_values_are_dropped_not_clamped(self):
        status, got = self.write({"updated": self.now, "cpu_temp_c": True, "cpu_package_w": "21",
                                  "mobo_temp_c": 999, "fan_rpm": [1e9, -1, "x", None, True, 1200, {"a": 1}] + [100] * 500,
                                  "disk_temp_c": {"nested": [40]}, "list": [{"label": "\x1b" + "L" * 99,
                                                                            "value": 1, "unit": "u" * 50}, "x"]})
        self.assertEqual(status, "ok")
        self.assertEqual((got["cpu_temp_c"], got["cpu_package_w"], got["mobo_temp_c"]), (None, None, None))
        self.assertEqual(got["fan_rpm"], [1200, 100, 100, 100])
        self.assertEqual(got["disk_temp_c"], [])
        self.assertEqual((len(got["list"][0]["label"]), len(got["list"][0]["unit"])), (40, 8))
        json.dumps(got, allow_nan=False)

    def test_nan_spelled_as_json_constant(self):
        status, got = self.write('{"updated": %s, "cpu_temp_c": NaN, "cpu_package_w": Infinity}' % self.now)
        self.assertEqual((status, got["cpu_temp_c"], got["cpu_package_w"]), ("ok", None, None))

    def test_folder_and_link_are_refused(self):
        self.path.mkdir()
        self.assertEqual(s.read_sensors(self.path, self.now), ("invalid", None))
        target = self.dir / "elsewhere.json"
        target.write_text(json.dumps({"updated": self.now, "cpu_temp_c": 50}))
        link = self.dir / "link.json"
        try:
            os.symlink(target, link)
        except (OSError, NotImplementedError):
            self.skipTest("symlinks need a privilege here")
        self.assertEqual(s.read_sensors(link, self.now), ("invalid", None))


class Perf(unittest.TestCase):
    def test_counter_reads_a_plausible_percent_or_none(self):
        counter = s.PerfCounter()
        time.sleep(0.2)
        first = counter.percent()
        self.assertTrue(first is None or 1 <= first <= 400, first)


if __name__ == "__main__":
    unittest.main()
