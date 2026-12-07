"""`pocketwatch doctor`: what works on this laptop, what this OS does not give, and what to fix.

Every row is one of: ok; unavailable (the OS or the hardware does not provide it; why); fix (something the owner
can change; how). The exit code is 1 when any row needs a fix.
"""
from __future__ import annotations

import json
import shutil
import time
from dataclasses import asdict, dataclass
from pathlib import Path

from pocketwatch import app, home
from pocketwatch import sensors as agent_sensors

TEMP_WHY = {
    "windows": "Windows gives temperatures only to administrators: run HWiNFO in sensors-only mode or a sensor "
               "helper (see docs/SENSORS.md)",
    "macos": "macOS gives CPU temperature only to administrators: see docs/SENSORS.md for a sensor helper",
    "linux": "no kernel temperature sensor found: install lm-sensors and run sudo sensors-detect",
}


@dataclass
class Check:
    name: str
    state: str          # "ok" | "unavailable" | "fix"
    detail: str
    fix: str | None = None


def _sensors(plat) -> dict | None:
    _, from_file = agent_sensors.read_sensors(home.state_file("sensors.json"), time.time())
    from_hw = None
    if plat.name == "windows":
        from pocketwatch.hwinfo import HwinfoSource
        _, from_hw = HwinfoSource().read()
    return from_hw or from_file or plat.sensors()


def _safe(fn, default=None):
    try:
        return fn()
    except Exception:  # noqa: BLE001 - a broken probe is a row, not a crash
        return default


def _claude() -> Check:
    exe = shutil.which("claude") or next(
        (str(p) for p in (Path.home() / ".local" / "bin" / n for n in ("claude.exe", "claude")) if p.exists()), None)
    projects = Path.home() / ".claude" / "projects"
    if exe:
        return Check("Claude Code", "ok", "found" + ("; sessions are listed" if projects.is_dir() else ""))
    return Check("Claude Code", "unavailable", "not installed (optional: session status and AI actions)")


def checks(plat, port: int, running=None) -> list[Check]:
    from pocketwatch import cli
    running = running or cli.already_running
    rows = []
    rows.append(Check("Agent", "ok", f"running on port {port}") if _safe(lambda: running(port), False) else
                Check("Agent", "fix", f"not running on port {port}", "pocketwatch start (or pocketwatch setup)"))
    a = _safe(plat.autostart_status)
    rows.append(Check("Starts at login", "ok" if a and a.ok else "fix", a.detail if a else "unknown",
                      None if a and a.ok else "pocketwatch setup"))
    f = _safe(lambda: plat.firewall_status(port))
    rows.append(Check("Firewall", "ok" if f and f.ok else "fix", f.detail if f else "unknown",
                      None if f and f.ok else (f.fix if f else "pocketwatch setup")))
    phones = _safe(lambda: app.device_store().count() if app.cert_path().exists() else 0, 0)
    rows.append(Check("Paired phones", "ok", f"{phones} paired") if phones else
                Check("Paired phones", "fix", "none yet", "open the Pocketwatch app on your phone and tap this laptop"))
    ip = _safe(app.lan_ip, "127.0.0.1")
    rows.append(Check("Network address", "ok", ip) if ip and not ip.startswith("127.") else
                Check("Network address", "fix", "no network address", "connect this laptop to Wi-Fi"))
    tail = _safe(lambda: app.TailnetAddresses()(), [])
    rows.append(Check("Tailscale", "ok", ", ".join(tail)) if tail else
                Check("Tailscale", "unavailable", "not connected (optional: reach the laptop away from home)"))
    s = _safe(lambda: _sensors(plat)) or {}
    temp = s.get("cpu_temp_c")
    rows.append(Check("CPU temperature", "ok", f"{temp:.0f} °C from {s.get('source', 'a sensor')}") if temp is not None
                else Check("CPU temperature", "unavailable", TEMP_WHY.get(plat.name, "not available on this system")))
    fans = s.get("fan_rpm") or []
    rows.append(Check("Fans", "ok", ", ".join(f"{r} rpm" for r in fans)) if fans else
                Check("Fans", "unavailable", "no fan speed reported to a normal user"))
    b = _safe(plat.battery)
    rows.append(Check("Battery health", "ok", f"{b['health_pct']:.0f} %") if b and b.get("health_pct") is not None
                else Check("Battery health", "unavailable", "no battery reported (a desktop, or the OS hides it)"))
    w = _safe(plat.wifi)
    rows.append(Check("Wi-Fi", "ok", f"{w.get('ssid') or 'connected'}, signal {w.get('signal_pct')} %") if w else
                Check("Wi-Fi", "unavailable", "not on Wi-Fi, or the OS does not report it"))
    g = _safe(plat.gpu)
    rows.append(Check("GPU", "ok", g.get("name", "GPU")) if g else
                Check("GPU", "unavailable", "no NVIDIA or AMD GPU readable"))
    rows.append(_safe(_claude, Check("Claude Code", "unavailable", "could not check")))
    return rows


MARKS = {"ok": "✓", "unavailable": "–", "fix": "!"}


def main(plat, port: int, as_json: bool = False) -> int:
    rows = checks(plat, port)
    if as_json:
        print(json.dumps([asdict(r) for r in rows], ensure_ascii=False, indent=2))
    else:
        width = max(len(r.name) for r in rows)
        for r in rows:
            print(f"{MARKS[r.state]} {r.name:<{width}}  {r.detail}")
            if r.state == "fix" and r.fix:
                print(f"  {'':<{width}}  fix: {r.fix}")
        print("\n✓ works   – not available on this laptop   ! needs a fix")
    return 1 if any(r.state == "fix" for r in rows) else 0
