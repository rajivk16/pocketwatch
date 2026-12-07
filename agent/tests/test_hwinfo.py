"""HWiNFO64 "Report value in Gadget" registry readings: parsing, mapping, freshness. Never touches the registry."""
import json
import unittest

import support  # noqa: F401

from pocketwatch import hwinfo as hw


def vsb(*rows):
    """Registry values for rows of (label, value text, raw text)."""
    values = {}
    for i, (label, shown, raw) in enumerate(rows):
        values.update({f"Sensor{i}": "CPU [#0]", f"Label{i}": label, f"Value{i}": shown, f"ValueRaw{i}": raw,
                       f"Color{i}": "004000"})
    return values


NORMAL = vsb(("Core Max", "71 °C", "71"), ("CPU Package", "74.0 °C", "74.0"), ("CPU Package Power", "21.4 W", "21.4"),
             ("GPU Temperature", "62 °C", "62"), ("Drive Temperature", "41 °C", "41"), ("CPU Fan", "2650 RPM", "2650"),
             ("Motherboard", "44 °C", "44"), ("Total CPU Usage", "12.5 %", "12.5"))


class Parse(unittest.TestCase):
    def test_units(self):
        self.assertEqual(hw.unit_of("62.0 °C"), "°C")
        self.assertEqual(hw.unit_of("62,0 Â°C"), "°C")  # mojibake from a wrong code page
        self.assertEqual(hw.unit_of("140 °F"), "°F")
        self.assertEqual(hw.unit_of("2100 RPM"), "RPM")
        self.assertEqual(hw.unit_of("3.1 W"), "W")
        self.assertEqual(hw.unit_of("x"), "")

    def test_numbers_prefer_raw_and_accept_commas(self):
        got = hw.entries(vsb(("A", "61 °C", "62,5"), ("B", "63,5 °C", ""), ("C", "140 °F", "140")))
        self.assertEqual(got, [("A", 62.5, "°C"), ("B", 63.5, "°C"), ("C", 60.0, "°C")])

    def test_garbage_and_oversized_values(self):
        got = hw.entries(vsb(("", "1 W", "1"), ("NaN", "nan °C", "nan"), ("Huge", "1e999", "9" * 40),
                             ("L" * 99, "\x1b[31m55 °C" + "x" * 99, "55")))
        self.assertEqual(len(got), 1)
        label, value, unit = got[0]
        self.assertEqual((len(label), value), (40, 55.0))
        self.assertLessEqual(len(unit), 8)

    def test_at_most_64_entries_and_stops_at_a_gap(self):
        many = vsb(*[(f"T{i}", "1 W", "1") for i in range(100)])
        self.assertEqual(len(hw.entries(many)), 64)
        gap = vsb(("A", "1 W", "1"))
        gap.update({"Label5": "late", "Value5": "1 W", "ValueRaw5": "1"})
        self.assertEqual(len(hw.entries(gap)), 1)


class Mapping(unittest.TestCase):
    def test_normal(self):
        got = hw.map_entries(hw.entries(NORMAL))
        self.assertEqual((got["cpu_temp_c"], got["cpu_package_w"], got["fan_rpm"], got["disk_temp_c"],
                          got["mobo_temp_c"], got["source"], got["age_s"]), (74.0, 21.4, [2650], [41], 44.0, "hwinfo", 0))
        self.assertEqual(len(got["list"]), 8)
        self.assertEqual(got["list"][0], {"label": "Core Max", "value": 71.0, "unit": "°C"})
        json.dumps(got, allow_nan=False)

    def test_priority_tctl_before_core_max(self):
        got = hw.map_entries(hw.entries(vsb(("Core Max", "80 °C", "80"), ("CPU (Tctl/Tdie)", "77 °C", "77"))))
        self.assertEqual(got["cpu_temp_c"], 77.0)

    def test_non_english_labels_fall_to_the_cpu_rule(self):
        got = hw.map_entries(hw.entries(vsb(("CPU-Paket", "66 °C", "66"), ("Lüfter", "1200 RPM", "1200"))))
        self.assertEqual(got["cpu_temp_c"], 66.0)
        got = hw.map_entries(hw.entries(vsb(("Temperatura CPU", "58 °C", "58"))))
        self.assertEqual(got["cpu_temp_c"], 58.0)

    def test_cpu_rule_needs_a_temperature(self):
        got = hw.map_entries(hw.entries(vsb(("CPU Package Power", "20 W", "20"), ("Total CPU Usage", "5 %", "5"))))
        self.assertIsNone(got["cpu_temp_c"])
        self.assertEqual(got["cpu_package_w"], 20.0)

    def test_out_of_range_is_dropped(self):
        got = hw.map_entries(hw.entries(vsb(("CPU Package", "400 °C", "400"), ("Fan", "99999 RPM", "99999"),
                                            ("CPU Package Power", "900 W", "900"))))
        self.assertEqual((got["cpu_temp_c"], got["fan_rpm"], got["cpu_package_w"]), (None, [], None))

    def test_lists_are_capped(self):
        rows = [(f"Fan {i}", "1000 RPM", "1000") for i in range(6)] + [(f"Drive {i} Temperature", "40 °C", "40")
                                                                        for i in range(6)]
        got = hw.map_entries(hw.entries(vsb(*rows)))
        self.assertEqual((len(got["fan_rpm"]), len(got["disk_temp_c"]), len(got["list"])), (4, 4, 10))

    def test_nothing_readable(self):
        self.assertIsNone(hw.map_entries([]))


class Source(unittest.TestCase):
    def source(self, values, running=True):
        clock = [0.0]
        checks = []
        src = hw.HwinfoSource(reader=lambda: values, running=lambda: checks.append(1) or running,
                              clock=lambda: clock[0])
        return src, clock, checks

    def test_running(self):
        src, _, _ = self.source(NORMAL)
        status, got = src.read()
        self.assertEqual((status, got["cpu_temp_c"]), ("running", 74.0))

    def test_missing_key(self):
        src, _, checks = self.source(None)
        self.assertEqual(src.read(), ("absent", None))
        self.assertEqual(checks, [])

    def test_not_running_means_stale_values_are_ignored(self):
        src, _, _ = self.source(NORMAL, running=False)
        self.assertEqual(src.read(), ("not_running", None))

    def test_reader_errors(self):
        src = hw.HwinfoSource(reader=lambda: 1 / 0, running=lambda: True, clock=lambda: 0.0)
        self.assertEqual(src.read(), ("absent", None))

    def test_cadence(self):
        reads = []
        src = hw.HwinfoSource(reader=lambda: reads.append(1) or NORMAL, running=lambda: True, clock=lambda: clock[0])
        clock = [0.0]
        src.read()
        clock[0] = 1.0
        src.read()
        self.assertEqual(len(reads), 1)
        clock[0] = 2.0
        src.read()
        self.assertEqual(len(reads), 2)

    def test_running_check_every_five_seconds(self):
        src, clock, checks = self.source(NORMAL)
        for t in (0, 2, 4, 6):
            clock[0] = t
            src.read()
        self.assertEqual(len(checks), 2)  # at 0 and 6

    def test_real_registry_read_is_safe(self):
        values = hw.read_registry()
        self.assertTrue(values is None or isinstance(values, dict))


if __name__ == "__main__":
    unittest.main()
