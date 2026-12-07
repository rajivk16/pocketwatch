"""Per-address abuse limits: a failure lockout (bad tokens) and a sliding-window rate limiter."""
import collections
import threading
import time

MAX_TRACKED = 1024  # addresses remembered at once; stale ones are pruned first


class Lockout:
    """After `after` failures within `seconds`, the key is locked until that window ends."""

    def __init__(self, after=5, seconds=60.0, clock=time.monotonic):
        self.after, self.seconds, self._clock = after, seconds, clock
        self._fails = {}  # key -> (count, window start)
        self._lock = threading.Lock()

    def locked(self, key: str) -> bool:
        with self._lock:
            n, t0 = self._fails.get(key, (0, 0.0))
            return n >= self.after and self._clock() - t0 < self.seconds

    def fail(self, key: str):
        with self._lock:
            now = self._clock()
            n, t0 = self._fails.get(key, (0, 0.0))
            if now - t0 > self.seconds:
                n, t0 = 0, now
            self._fails[key] = (n + 1, t0)
            if len(self._fails) > MAX_TRACKED:
                self._fails = {k: v for k, v in self._fails.items() if now - v[1] <= self.seconds}

    def reset(self):
        with self._lock:
            self._fails.clear()


class RateLimiter:
    """At most `limit` allowed hits per key in any `window_s` seconds. Refused hits are not recorded."""

    def __init__(self, limit: int, window_s: float, clock=time.monotonic):
        self.limit, self.window_s, self._clock = limit, window_s, clock
        self._hits = {}  # key -> deque of hit times
        self._lock = threading.Lock()

    def allow(self, key: str) -> bool:
        with self._lock:
            now = self._clock()
            hits = self._hits.setdefault(key, collections.deque())
            while hits and now - hits[0] >= self.window_s:
                hits.popleft()
            if len(hits) >= self.limit:
                return False
            hits.append(now)
            if len(self._hits) > MAX_TRACKED:
                self._hits = {k: h for k, h in self._hits.items() if h and now - h[-1] < self.window_s}
            return True

    def reset(self):
        with self._lock:
            self._hits.clear()
