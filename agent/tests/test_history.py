"""The 24 h history: one-minute buckets of min/mean/max, persisted, served by GET /history."""
import json
import tempfile
import unittest
from pathlib import Path

import support
from support import LiveAgent

from pocketwatch.history import History


class Clock:
    def __init__(self, t=1_000_020.0):  # 20 s into a minute
        self.t = t

    def __call__(self):
        return self.t


class Store(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.path = Path(d.name) / "history.json"
        self.clock = Clock()

    def test_three_samples_in_one_bucket(self):
        h = History(clock=self.clock)
        for v in (10.0, 20.0, 31.0):
            h.add({"cpu": v})
        self.assertEqual(h.query(["cpu"], 600)["series"]["cpu"][-1], [10.0, 20.3, 31.0])

    def test_gap_is_null(self):
        h = History(clock=self.clock)
        h.add({"cpu": 5.0})
        self.clock.t += 180
        h.add({"cpu": 7.0})
        cpu = h.query(["cpu"], 600)["series"]["cpu"]
        self.assertEqual(cpu[-4:], [[5.0, 5.0, 5.0], None, None, [7.0, 7.0, 7.0]])

    def test_span_600_has_ten_buckets_oldest_first(self):
        h = History(clock=self.clock)
        q = h.query(["cpu", "ram"], 600)
        self.assertEqual((q["bucket_s"], len(q["series"]["cpu"]), len(q["series"]["ram"])), (60, 10, 10))
        self.assertEqual(q["end"] % 60, 0)

    def test_old_buckets_are_dropped(self):
        h = History(clock=self.clock, span_s=600)
        h.add({"cpu": 1.0})
        self.clock.t += 3600
        h.add({"cpu": 2.0})
        self.assertEqual(h.bucket_count(), 1)

    def test_missing_and_non_finite_values_are_skipped(self):
        h = History(clock=self.clock)
        h.add({"cpu": None, "ram": float("nan"), "gpu": 12.0, "unknown": 3.0})
        q = h.query(["ram", "gpu"], 600)["series"]
        self.assertEqual((q["ram"][-1], q["gpu"][-1]), (None, [12.0, 12.0, 12.0]))

    def test_save_and_load(self):
        h = History(path=self.path, clock=self.clock)
        h.add({"cpu": 42.0})
        h.save()
        again = History(path=self.path, clock=self.clock)
        again.load()
        self.assertEqual(again.query(["cpu"], 600)["series"]["cpu"][-1], [42.0, 42.0, 42.0])

    def test_corrupt_file_starts_empty_and_is_kept_aside(self):
        self.path.write_text("{not json")
        h = History(path=self.path, clock=self.clock)
        h.load()
        self.assertEqual(h.bucket_count(), 0)
        self.assertTrue(self.path.with_name("history.json.bad").exists())

    def test_wrong_shape_starts_empty(self):
        self.path.write_text(json.dumps({"v": 1, "bucket_s": 60, "buckets": {"x": "y"}}))
        h = History(path=self.path, clock=self.clock)
        h.load()
        self.assertEqual(h.bucket_count(), 0)


class Route(unittest.TestCase):
    def setUp(self):
        self.history = History(clock=Clock())
        self.history.add({"cpu": 50.0})
        self.live = LiveAgent(history=self.history).start()
        self.addCleanup(self.live.stop)

    def test_needs_a_token(self):
        self.assertEqual(self.live.call("GET", "/history?series=cpu", token=None)[0], 401)

    def test_at_most_two_series(self):
        self.assertEqual(self.live.call("GET", "/history?series=cpu,ram,gpu")[0], 400)

    def test_span_must_be_a_known_one(self):
        self.assertEqual(self.live.call("GET", "/history?series=cpu&span=999")[0], 400)

    def test_unknown_series(self):
        self.assertEqual(self.live.call("GET", "/history?series=passwords")[0], 400)

    def test_valid(self):
        code, body = self.live.call("GET", "/history?series=cpu,ram&span=600")
        self.assertEqual(code, 200)
        self.assertEqual(set(body), {"bucket_s", "end", "series"})
        self.assertEqual(body["series"]["cpu"][-1], [50.0, 50.0, 50.0])
        self.assertEqual(len(body["series"]["ram"]), 10)

    def test_default_span_is_an_hour(self):
        self.assertEqual(len(self.live.call("GET", "/history?series=cpu")[1]["series"]["cpu"]), 60)


class NoHistory(unittest.TestCase):
    def test_agent_without_history_says_so(self):
        with LiveAgent() as live:
            self.assertEqual(live.call("GET", "/history?series=cpu")[0], 404)


if __name__ == "__main__":
    unittest.main()
