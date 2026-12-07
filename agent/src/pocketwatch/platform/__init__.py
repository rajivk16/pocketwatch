"""The one place that knows which OS the agent runs on. `current()` returns its `Platform`."""
from __future__ import annotations

import functools
import sys

from pocketwatch.platform.base import Platform, Result  # noqa: F401


@functools.lru_cache(maxsize=1)
def current() -> Platform:
    if sys.platform == "win32":
        from pocketwatch.platform.windows import WindowsPlatform
        return WindowsPlatform()
    if sys.platform == "darwin":
        from pocketwatch.platform.macos import MacPlatform
        return MacPlatform()
    from pocketwatch.platform.linux import LinuxPlatform
    return LinuxPlatform()
