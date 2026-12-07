"""macOS readings from captured output: ioreg AppleSmartBattery (Apple Silicon and Intel) and system_profiler Wi-Fi."""
import json
import plistlib
import unittest

import support  # noqa: F401

from pocketwatch.platform import macos

APPLE_SILICON = {"AppleRawMaxCapacity": 4382, "DesignCapacity": 4563, "MaxCapacity": 100, "Voltage": 12650,
                 "Amperage": 2 ** 64 - 1250, "CycleCount": 212, "Temperature": 3050, "IsCharging": False,
                 "ExternalConnected": False}
INTEL = {"MaxCapacity": 5103, "DesignCapacity": 6669, "Voltage": 12871, "Amperage": 2150, "CycleCount": 480,
         "Temperature": 3121, "IsCharging": True, "ExternalConnected": True}


def ioreg(entry) -> bytes:
    return plistlib.dumps([entry])


class Battery(unittest.TestCase):
    def test_apple_silicon(self):
        b = macos.parse_smart_battery(ioreg(APPLE_SILICON))
        self.assertEqual(b["health_pct"], 96.0)
        self.assertEqual(b["volts"], 12.65)
        self.assertEqual(b["rate_w"], -15.81)          # unsigned wrap-around read as -1250 mA
        self.assertEqual(b["full_mwh"], 55432)          # 4382 mAh at 12.65 V

    def test_intel_uses_max_capacity_in_mah(self):
        b = macos.parse_smart_battery(ioreg(INTEL))
        self.assertEqual(b["health_pct"], 76.5)
        self.assertEqual(b["rate_w"], 27.67)

    def test_temperature_reading(self):
        self.assertEqual(macos.battery_temp_c(ioreg(APPLE_SILICON)), 30.5)

    def test_sensors_shape_carries_the_battery_temperature_as_a_reading(self):
        s = macos.battery_sensors(ioreg(APPLE_SILICON))
        self.assertIsNone(s["cpu_temp_c"])
        self.assertEqual(s["list"], [{"label": "Battery", "value": 30.5, "unit": "°C"}])
        self.assertEqual(s["source"], "macos")

    def test_missing_temperature_is_none_not_zero(self):
        entry = {k: v for k, v in APPLE_SILICON.items() if k != "Temperature"}
        self.assertIsNone(macos.battery_temp_c(ioreg(entry)))
        self.assertIsNone(macos.battery_sensors(ioreg(entry)))

    def test_truncated_plist_is_none(self):
        self.assertIsNone(macos.parse_smart_battery(ioreg(APPLE_SILICON)[:80]))
        self.assertIsNone(macos.battery_sensors(b""))

    def test_desktop_mac_without_battery(self):
        self.assertIsNone(macos.parse_smart_battery(plistlib.dumps([])))


def airport(network=None) -> str:
    iface = {"_name": "en0"}
    if network is not None:
        iface["spairport_current_network_information"] = network
    return json.dumps({"SPAirPortDataType": [{"spairport_airport_interfaces": [iface]}]})


NETWORK = {"_name": "Home Net", "spairport_network_channel": "149 (5GHz, 80MHz)",
           "spairport_network_phymode": "802.11ax", "spairport_network_rate": 1200,
           "spairport_signal_noise": "-55 dBm / -92 dBm"}


class Wifi(unittest.TestCase):
    def test_connected(self):
        self.assertEqual(macos.parse_airport(airport(NETWORK)),
                         {"ssid": "Home Net", "signal_pct": 90, "rx_mbps": None, "tx_mbps": 1200.0,
                          "radio": "802.11ax", "band": "5 GHz"})

    def test_redacted_ssid_is_left_out(self):
        w = macos.parse_airport(airport({**NETWORK, "_name": "<redacted>"}))
        self.assertEqual(w["ssid"], "")

    def test_2ghz_channel(self):
        self.assertEqual(macos.parse_airport(airport({**NETWORK, "spairport_network_channel": "6 (2GHz, 20MHz)"}))["band"],
                         "2.4 GHz")

    def test_not_connected(self):
        self.assertIsNone(macos.parse_airport(airport()))

    def test_garbage(self):
        self.assertIsNone(macos.parse_airport("{"))
        self.assertIsNone(macos.parse_airport(json.dumps({"SPAirPortDataType": []})))


if __name__ == "__main__":
    unittest.main()
