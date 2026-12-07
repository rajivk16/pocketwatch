"""24 hours of one-minute buckets (min, mean, max) for a few readings, so the phone can draw history it was not
awake for. Kept in memory, saved to `history.json` every 5 minutes and at exit; a damaged file is set aside
(`history.json.bad`) and the store starts empty. Served by `GET /history` (see docs/PROTOCOL.md, v3.2)."""
from __future__ import annotations

import json
import math
import os
import threading
import time
from pathlib import Path

SERIES = ("cpu", "ram", "gpu", "gpu_temp", "cpu_temp", "net_down", "net_up", "battery", "disk_read", "disk_write")
SPANS = (600, 3600, 21600, 86400)
MAX_SERIES_PER_QUERY = 2
MAX_FILE_BYTES = 2 * 1024 * 1024
SAVE_EVERY_S = 300.0


class History:
    def __init__(self, series: tuple = SERIES, bucket_s: int = 60, span_s: int = 86400, path: Path | None = None,
                 clock=time.time):
        self.series, self.bucket_s, self.span_s, self.path, self._clock = series, bucket_s, span_s, path, clock
        self._buckets: dict[int, dict[str, list]] = {}  # bucket index -> name -> [min, sum, count, max]
        self._lock = threading.Lock()

    def _index(self) -> int:
        return int(self._clock() // self.bucket_s)

    def _prune(self, now_index: int):
        oldest = now_index - self.span_s // self.bucket_s + 1
        for i in [i for i in self._buckets if i < oldest]:
            del self._buckets[i]

    def add(self, values: dict):
        i = self._index()
        with self._lock:
            bucket = self._buckets.setdefault(i, {})
            for name in self.series:
                v = values.get(name)
                if isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v):
                    continue
                cell = bucket.get(name)
                if cell is None:
                    bucket[name] = [float(v), float(v), 1, float(v)]
                else:
                    cell[0], cell[1], cell[2], cell[3] = min(cell[0], v), cell[1] + v, cell[2] + 1, max(cell[3], v)
            self._prune(i)

    def bucket_count(self) -> int:
        with self._lock:
            return len(self._buckets)

    def query(self, names: list[str], span_s: int) -> dict:
        now = self._index()
        count = span_s // self.bucket_s
        with self._lock:
            series = {}
            for name in names:
                row = []
                for i in range(now - count + 1, now + 1):
                    cell = self._buckets.get(i, {}).get(name)
                    row.append(None if cell is None else
                               [round(cell[0], 1), round(cell[1] / cell[2], 1), round(cell[3], 1)])
                series[name] = row
        return {"bucket_s": self.bucket_s, "end": (now + 1) * self.bucket_s, "series": series}

    def save(self):
        if self.path is None:
            return
        with self._lock:
            data = {"v": 1, "bucket_s": self.bucket_s,
                    "buckets": {str(i): b for i, b in self._buckets.items()}}
        tmp = self.path.with_name(self.path.name + ".tmp")
        try:
            tmp.write_text(json.dumps(data, separators=(",", ":")), encoding="utf-8")
            try:
                from pocketwatch.home import restrict
                restrict(tmp)
            except OSError:
                pass
            os.replace(tmp, self.path)
        except OSError:
            tmp.unlink(missing_ok=True)

    def load(self):
        if self.path is None or not self.path.exists():
            return
        try:
            if self.path.stat().st_size > MAX_FILE_BYTES:
                raise ValueError("too large")
            data = json.loads(self.path.read_text(encoding="utf-8"))
            buckets = self._valid(data)
        except (OSError, ValueError, TypeError):
            try:
                os.replace(self.path, self.path.with_name(self.path.name + ".bad"))
            except OSError:
                pass
            return
        with self._lock:
            self._buckets = buckets
            self._prune(self._index())

    def _valid(self, data) -> dict:
        if not isinstance(data, dict) or data.get("v") != 1 or data.get("bucket_s") != self.bucket_s:
            raise ValueError("unknown format")
        raw = data.get("buckets")
        if not isinstance(raw, dict):
            raise ValueError("no buckets")
        out = {}
        for key, bucket in raw.items():
            index = int(key)
            if not isinstance(bucket, dict):
                raise ValueError("bad bucket")
            cells = {}
            for name, cell in bucket.items():
                if name not in self.series:
                    continue
                if (not isinstance(cell, list) or len(cell) != 4
                        or not all(isinstance(x, (int, float)) and math.isfinite(x) for x in cell) or cell[2] < 1):
                    raise ValueError("bad cell")
                cells[name] = [float(cell[0]), float(cell[1]), int(cell[2]), float(cell[3])]
            out[index] = cells
        return out
