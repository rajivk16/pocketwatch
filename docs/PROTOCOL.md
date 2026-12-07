# Pocketwatch protocol and product spec v3

The owner's personal "widget sanctuary": the laptop's pulse on the phone's home screen, live on home Wi-Fi.
Goal for v3: a product-grade app. Zero-setup connection, many detailed widgets, premium retro-print design,
clean and tested code. Read `docs/DESIGN.md` for the look.

## 1. Experience contract

1. **Install, open, done.** On the same Wi-Fi the app finds the laptop by itself (mDNS), shows "LAPTOP-NAME
   found", one tap on Pair, the laptop shows an approval dialog with a 4-digit code that matches the phone, one
   click on Approve. Nothing is typed. QR scanning stays as a fallback.
2. **Always connected.** The foreground service polls once a second on Wi-Fi with the screen on. It survives
   reboot, IP changes (mDNS re-find), laptop sleep/wake, router restarts, Wi-Fi switching. States are honest and
   beautiful: Live, Waking (laptop asleep), Off Wi-Fi, Unreachable, Re-pair needed. Never a blank widget.
3. **Widgets are the product.** Eight widgets (section 4), each resizable, each with a Print setup screen, each
   showing real detail (sparklines, per-core bars, top processes, sessions list), not just two numbers.
4. **Everything moves with intent.** App: paper-landing entrances, ink-plate settling, struck buttons, counting
   numerals, haptics, a live hero poster. Widgets redraw each second.
5. **Safe.** Pinned TLS (certificate from the laptop, no CA), per-device tokens, approval on the laptop,
   allowlisted actions only, no cleartext, no backups of secrets, bounded parsing of every network reply.

## 2. Protocol v3 (laptop agent <-> phone)

Transport: HTTPS, TLS 1.2+, the agent's self-signed ECDSA P-256 certificate, port 8765, listening on
0.0.0.0 (every interface, the Tailscale one included). Clients must be loopback or in private ranges (RFC1918,
link-local, and 100.64.0.0/10, the CGNAT block Tailscale addresses come from); a public address is dropped
before the TLS handshake, with no reply. At most 32 connections at once and 4 per address; each connection has
10 s in total; request headers at most 32 lines of 8 KB. Rate limits and lockouts are per address, the same for a
Tailscale address as for a LAN one. JSON bodies. HTTP/1.0, one request per connection. All errors are `{}` or
`{"error":"..."}` with the right status.

Pairing dialogs: at most 4 in 10 minutes for the whole laptop (every address together); a reveal over that
budget answers 429 and opens nothing. The dialog names the requesting address next to the phone's name.

Auth: header `X-Token: <token>`. Every paired device has its own token. New installs have no shared token; a
`token` file left by an earlier install stays valid as device "Legacy phone" until it is revoked (which deletes
it).

### Unauthenticated (rate limited per IP, private IPs only)
- `GET /hello` -> `{"v":3,"name":"LAPTOP-EXAMPLE","fp":"<sha256 hex of the certificate DER>","paired":N,
  "cert":"<DER, base64url>"}`. `v` is the protocol version; `3` means commit-then-reveal pairing (below). The
  phone fetches `/hello` (pinned) before pairing and refuses to pair with `v < 3`, showing "Update the laptop
  agent".
  Optional `"alt":["100.x.y.z"]` (protocol v3, additive; no version bump): the laptop's own Tailscale IPv4
  addresses (local interfaces in 100.64.0.0/10), sorted, at most 2, each a canonical dotted quad in that range;
  absent when there are none. The agent rescans its interfaces at most every 30 s. The phone stores the first
  valid one as the laptop's alternate address (SPEC section 3, "Away from home") and uses it off Wi-Fi.
- Pairing is commit-then-reveal, so neither side can choose its input after seeing the other's:
  1. `POST /pair/request` body `{"device":"Pixel 8","commit":"<64 lowercase hex>"}` where the phone picked a
     secret 16-byte nonce `n` and `commit = hex(SHA256(n))` (SHA-256 of the raw bytes).
     -> `202 {"id":"<pair id, 22+ url-safe chars>","nl":"<the laptop's own 16 random bytes, base64url>",
     "reveal_s":15,"expires_s":90}`; `400` for any other body (including the v2 `nonce` body); `409` if another
     request is pending (or the device list is full); `429` when rate limited (max 3 requests per 5 minutes per
     IP). No code exists yet and no dialog opens.
  2. `POST /pair/reveal` body `{"id":"<id>","nonce":"<n, base64url, 22 chars, padding optional>"}`
     -> `200 {"code":"4821"}` once `SHA256(n) == commit` (compared in constant time). Only now does the laptop
     compute the code and open a topmost approval dialog (Windows MessageBoxTimeoutW, in the user session)
     showing the device name and the code, with Yes and No (default No). Errors: `400` bad body, `404` unknown
     id, `403` the nonce does not match the commit (the request is burned: state `denied`, no retry on that id),
     `409` already revealed (one reveal per request), `410` the request is over (expired, denied or approved).
  3. `GET /pair/status?id=<id>` -> `{"state":"pending"|"approved"|"denied"|"expired"}`; when `approved`, also
     `{"token":"<new per-device token>","device_id":"<id>"}` exactly once (then the entry is deleted).
  Timing: a request must be revealed within 15 s or it expires (a client that never reveals cannot hold the
  single pending slot); the whole request, dialog included, expires 90 s after `/pair/request`. Tokens are
  issued only after Yes. `/pair/reveal` sits behind the same gates as the other open routes (private clients,
  1 KB body cap, the 120 per minute open-route limit).
- The code (short authentication string):
  `code = uint32_be(SHA256(fp_hex + ":" + b64url(n) + ":" + b64url(nl))[0:4]) % 10000`, zero padded to 4
  digits, where `fp_hex` is the lowercase hex SHA-256 fingerprint of the certificate DER and `b64url` is
  base64url **without padding** of the raw 16 bytes (both sides re-encode the bytes; never hash the string as
  received). The laptop uses its own fingerprint; the phone uses the fingerprint of the certificate its pinned
  connection actually presented, computes the code locally, and aborts (nothing shown as matching, nothing
  stored) if the laptop's `code` differs. The person compares the two screens and presses Yes on the laptop.
  Test vector (both test suites): `fp_hex = "0123456789abcdef" x 4`, `n = 00 01 .. 0f`, `nl = 10 11 .. 1f` ->
  `b64url(n) = AAECAwQFBgcICQoLDA0ODw`, `b64url(nl) = EBESExQVFhcYGRobHB0eHw`, `commit =
  be45cb2605bf36bebde684841a28f0fd43c69850a3dce5fedba69928ee3a8991`, `code = 5091`.
- What the 4-digit code protects against: a man in the middle on the LAN (for example one spoofing the mDNS
  announcement with its own certificate) has to present a different certificate to the phone, so the phone's
  code and the laptop's code are computed from different fingerprints. Because the phone is bound to `n` by its
  commit before it sees `nl`, and the laptop is bound to `nl` before it sees `n`, the attacker cannot grind
  nonces to make the two codes agree: on each attempt they match by chance with probability about 1 in 10^4.
  Each attempt costs a pairing request (3 per 5 minutes per address, one pending at a time), shows a dialog on
  the laptop, and still needs a person to press Yes, so the residual risk is a 1-in-10^4 coincidence that the
  person then also approves. The code does not protect against a person who presses Yes without comparing, or
  against someone who can already run code on the laptop or the phone.

### Authenticated
- `GET /stats` (schema below), `GET /actions`, `POST /run`, `GET /run`, `POST /cancel` (unchanged from v2.1).
- `GET /devices` -> `{"devices":[{"id","name","created","last_seen","current":bool}]}`
- `POST /forget` body `{"id":"<device id>"}` or `{"id":"self"}` -> `{"ok":true}`; revokes that token.
Tokens are stored hashed (SHA-256 with a per-device salt) in `~/.pocketwatch/devices.json` (user-only ACL),
compared in constant time. Plaintext tokens are never written to disk by the agent after issue (a legacy
token file from an earlier install is the one exception, until it is revoked).

QR pairing link: `pocketwatch://pair?h=<private IPv4>&p=<port>&f=<sha256 of the certificate>&c=<certificate DER,
base64url>&n=<name>`. It carries no secret: the phone pins that certificate and then runs the same
request/reveal/approve flow as after discovery. (Agents before 1.0 also put `t=<shared token>` in it.)

### Discovery (mDNS / DNS-SD `_pocketwatch._tcp.local.`)
TXT keys: `v=2` (the TXT record's own format version; unchanged in protocol v3, so an installed app can still
re-find its laptop after an IP change; the pairing protocol version is `/hello`'s `v`), `n=<name, max 40>`, `fp=<64 hex>`, `p=<paired device count>`, and the certificate DER as
base64url split into ordered chunks of at most 200 characters in keys `c0`, `c1`, `c2`, ... (so the phone can
build its pinned trust store without a QR; it must verify `sha256(DER) == fp`). Re-announce when the address
changes. Never publish a token.

### Stats v2 (additive; every new field optional on the phone side, bounded on parse)
Existing: `host, cpu, ram, ram_used_gb, ram_total_gb, disk, battery, plugged, uptime_s, ts, claude_total,
claude_active, top_proc`. New:
`cores:[float]` per-core % (max 64), `cpu_mhz:int|null`, `swap:float`, `disk_read_mbps`, `disk_write_mbps`,
`net_down_kbps`, `net_up_kbps` (all >= 0, computed from psutil counters over the last second, non-loopback),
`procs:int`, `battery_secs:int|null`, `os:str`,
`top:[{"name":str(<=24),"cpu":float,"mem_mb":int}]` (3 highest CPU), `top_mem:[same]` (3 highest memory),
`gpu:{"name":str,"util":float,"mem_used_mb":int,"mem_total_mb":int,"temp_c":int|null}|null` (nvidia-smi if
present, sampled at most every 2 s, never blocking `/stats`),
`claude:[{"project":str(<=28),"working":bool,"idle_s":int}]` (max 8; derived from `~/.claude/projects`, the
project name is the last path segment of the encoded folder name, working = transcript changed in the last 20 s,
idle_s = seconds since last change).

### Stats v3.1 additions (additive; protocol stays v3; every field optional, `null`/absent when unavailable)
The agent runs as a normal user and never elevates, installs drivers or downloads anything. On Windows the CPU
temperature (ACPI thermal zones are empty on most laptops), fan speeds and disk SMART temperatures need
administrator rights, so they come only from an optional elevated source (HWiNFO or a sensor helper, below).
- `gpu` gains (same nvidia-smi call, every 2 s): `power_w` float|null (0..1000, 1 dp), `power_limit_w`
  float|null, `clock_mhz` int|null (SM clock, 0..10000), `clock_max_mhz` int|null, `pstate` str|null (only
  `P0`..`P99`), `throttle` [str] (max 8, from the hex mask `clocks_event_reasons.active`, or the older name
  `clocks_throttle_reasons.active`: 0x1 `idle`, 0x2 `app`, 0x4 `power`, 0x8 `hw`, 0x10 `sync`, 0x20 `thermal`,
  0x40 `hw-thermal`, 0x80 `power-brake`, 0x100 `display`; unknown bits ignored; `[]` when none or `[N/A]`).
  `idle` is normal on an idle GPU and is not trouble. A driver that rejects a field ("not a valid field") makes
  the agent fall back once to the older query and finally to the v2 five fields (then these keys are absent).
- `cpu_mhz` is now the effective clock on Windows: the base clock times the PDH counter `% Processor
  Performance` (added by its English name, so any Windows language; in-process, no subprocess), so it goes above
  `cpu_mhz_max` under turbo and well below it when throttled. Without the counter it is psutil's value as before.
  `cpu_mhz_max` int|null: psutil's max clock (on Windows the base clock, e.g. 2400 on an i5-9300H; 0 -> null).
  Throttling ratio for the app: `cpu_mhz / cpu_mhz_max`.
- `cpu_cores_physical` int|null; `threads` int|null and `handles` int|null (handles on Windows only): totals
  over all processes, gathered with every 10th process scan (about every 30 s).
- `wifi`: `{"ssid": str (<=32, printable), "signal_pct": int 0..100, "rx_mbps": float|null, "tx_mbps":
  float|null, "radio": str|null (<=16, `802.11n`), "band": "2.4 GHz"|"5 GHz"|"6 GHz"|null}` or null (no
  Wi-Fi, not connected, netsh missing or unparseable). From `netsh wlan show interfaces` (no admin) every 10 s on
  its own thread, 3 s timeout. Parsed by shape, not by translated key: the signal is the only value ending in
  `%` (no signal = not connected), the SSID is key `SSID` (else the first key containing SSID but not BSSID),
  the rates are the keys mentioning Mbps/Mbit (receive first; decimal comma accepted), the radio matches
  `802.11..`, the band comes from a `x GHz` value or from the channel (1..14 -> 2.4, 32..177 -> 5).
- `battery_detail`: `{"health_pct": float|null (full / design x 100, 1 dp, 0..150), "full_mwh": int|null,
  "design_mwh": int|null, "rate_w": float|null (charging positive, discharging negative, 0.0 when idle, 2 dp,
  -500..500), "volts": float|null (0..40)}` or null (no battery, WMI unavailable). One hidden `powershell.exe
  -NoProfile -NonInteractive` call (CIM `root/wmi`: BatteryFullChargedCapacity, BatteryStatus,
  BatteryStaticData; compact JSON, output capped at 16 KB, 8 s timeout) every 30 s on its own thread. When
  BatteryStaticData is empty (common, as on this laptop) the design capacity comes from `powercfg /batteryreport
  /xml` into a private temp folder (no admin, about 2 to 3 s), once per run (retried every 6 h if missing).
- `disks`: up to 4 `{"mount": "C:", "used_pct": float, "free_gb": float, "total_gb": float}` (1 dp), fixed
  local drives only (no removable, optical or network drives), every 30 s. `disk` (the system drive) stays.
- `sensors` (present only while a source is fresh): `{"cpu_temp_c": float|null (-20..150), "cpu_package_w":
  float|null (0..500), "fan_rpm": [int] (max 4, 0..20000), "disk_temp_c": [int] (max 4, -20..120),
  "mobo_temp_c": float|null (-20..120), "age_s": int, "source": "hwinfo"|"file", "list": [{"label": str (<=40),
  "value": float, "unit": str (<=8)}] (max 10 raw readings)}`. A value out of range or of the wrong type is
  left out, never clamped into a believable number. Top-level `cpu_temp_c` float repeats the winning source's
  CPU temperature when there is one. Sources are read at most every 2 s; HWiNFO wins over the file.
- `hwinfo`: `"running"` (HWiNFO64 runs and its gadget key exists), `"not_running"` (the key exists but no
  HWiNFO64 process: HWiNFO leaves stale values behind, so they are ignored), `"absent"` (no key); always present
  on Windows, null elsewhere.
- `sensor_helper`: `"ok"` | `"stale"` | `"invalid"` | `"none"` (no file), always present: the state of the
  sensor file below, so the app can explain what is missing.

**HWiNFO source.** HWiNFO64 (free) started elevated at logon by `scripts/setup-hwinfo.ps1` (run once by the owner)
publishes the readings ticked "Report value in Gadget" as string values in `HKCU\Software\HWiNFO64\VSB`:
`Sensor<i>`, `Label<i>`, `Value<i>` ("62.0 °C") and `ValueRaw<i>` ("62.0"), i = 0..N-1. The agent reads at
most 64 entries (labels cut to 40, values to 32 characters), takes the number from `ValueRaw` (else `Value`;
decimal comma accepted), the unit from `Value` (°F converted, mojibake `Â°C` tolerated) and maps, ignoring case:
`cpu_temp_c` = the first of `CPU Package`, `CPU (Tctl/Tdie)`, `CPU Die`, `Core Max`, else any label containing
`CPU` with a temperature; `cpu_package_w` = `CPU Package Power`; `fan_rpm` = labels containing `Fan` in RPM;
`disk_temp_c` = temperatures whose label mentions drive, disk, SSD, NVMe or HDD; `mobo_temp_c` = a temperature
labelled motherboard, mainboard or system. Whether HWiNFO64.EXE runs is checked at most every 5 s.

**Sensor helper file (integration point).** Any other elevated helper (not shipped) can write
`~/.pocketwatch/sensors.json` (or `$PW_HOME/sensors.json`):
`{"updated": <epoch s>, "cpu_temp_c": n, "cpu_package_w": n, "fan_rpm": [n], "disk_temp_c": [n], "mobo_temp_c":
n, "list": [{"label","value","unit"}]}` (all but `updated` optional). It counts only if it is a regular file (not
a link or folder) of at most 4 KB holding one JSON object whose `updated` is no more than 15 s old (and not more
than 15 s in the future, else `invalid`); booleans, strings and NaN are not numbers. Write it atomically
(temp file, then rename) every few seconds. The agent only reads it; nothing from the network names a path.

### v3.2 additions (additive; protocol stays v3)

**`GET /history?series=<a>[,<b>]&span=<s>`** (authenticated, same lockout as `/stats`). The agent keeps one-minute
buckets of each reading's min, mean and max for 24 hours (in memory, saved to `history.json` in the state folder
every 5 minutes and when stopped).

- `series`: one or two of `cpu`, `ram`, `gpu`, `gpu_temp`, `cpu_temp`, `net_down`, `net_up`, `battery`,
  `disk_read`, `disk_write` (the same units as `/stats`: %, °C, kbit/s, MB/s).
- `span`: `600`, `3600` (default), `21600` or `86400` seconds.
- 200: `{"bucket_s": 60, "end": <epoch s, the end of the newest bucket>, "series": {"cpu": [[min, mean, max] | null,
  ...]}}`, oldest first, exactly `span / 60` entries per series; `null` is a minute with no sample (the laptop
  slept or the agent was stopped). The newest bucket is the current, partial minute.
- 400 for an unknown series, more than two, a repeated one, or an unknown span; 404 when the agent keeps no
  history (an older agent answers 404 too, so the phone falls back to its own buffer).

**Sensors `source`** may also be `"kernel"` (Linux hwmon via the kernel) or `"macos"` (macOS: only the battery
temperature, as a `list` reading), besides `"hwinfo"` and `"file"`.

## 3. Phone architecture (Kotlin, no third-party runtime dependencies)

Package `io.github.rajivk16.pocketwatch` with sub-packages. Dependencies point inward only.
- `core`: small pure utilities (RingBuffer, formatting of rates/bytes/durations, clock abstraction, Result).
- `model`: immutable data (Stats v2 with bounded parsing, Run, ActionInfo, LaptopState enum, PairingOffer).
- `net`: `AgentClient` (pinned TLS, request/response, bounded reads), `Discovery` (NSD, cert from TXT),
  `Pairing` (parse link, SAS code, hello/request/reveal/poll flow), `PinnedTls`.
- `data`: `Vault` (Keystore AES-GCM), `Prefs`, `LaptopRepository` (single source of truth: current Stats, state,
  history ring buffers (cpu, ram, net down/up, 120 samples at 1 Hz), actions, run), observers via a tiny
  listener list posted to the main thread. No globals scattered around; one `AppGraph` object owns singletons.
- `service`: `LiveService` (foreground, poll loop, screen/network gating, backoff, re-discovery, boot restart),
  `ActionRunner`.
- `widget`: the **Print kit** (pure drawing primitives: ink palette, typefaces, numeral with misregistration,
  gauge (dots/bars), sparkline, ring, list row, stamp, button, rule, poster), a **layout engine** that turns
  (data, size) into a display list of positioned primitives (pure Kotlin, unit-testable), a Canvas **painter**,
  one `WidgetKind` per widget (title, blurb, min size, renderer, options), providers (thin), configuration.
- `ui`: single `MainActivity` hosting screens (Live, Widgets, Actions, Laptop) with a custom retro tab bar,
  onboarding (Find, Pair, Done) and `WidgetConfigActivity`. Custom views draw with the same Print kit so the app and
  the widgets look like one object. All animation through `Motion`.
Away from home (3.1): the paired laptop may have an alternate address (its Tailscale IPv4, learned from `/hello`
`alt` or typed on the Laptop tab as "Remote address"; validated: canonical dotted quad, private or 100.64.0.0/10).
On Wi-Fi the LAN address is polled first and the alternate when LAN does not answer; off Wi-Fi only the
alternate (2 s with an app screen visible, 15 s for widgets alone; screen off still pauses). Off Wi-Fi with no
alternate stays OFF WI-FI. Same token, same pinned certificate on both addresses. Details: `ARCHITECTURE.md`,
"Poll policy".
Quality gates: `./gradlew lintRelease testDebugUnitTest assembleRelease` clean (warnings are errors); layout tests
assert for every widget at every size in a matrix (110x110 .. 360x400 dp) that no primitive overlaps another,
leaves the canvas, or has text wider than its box (use a fake text measurer); parsers are fuzz-tested with
malformed input; no `!!`, no deprecated APIs without a justified suppress; KDoc on public types; each file < 400
lines. `tools/verify.cmd` runs everything (lint, unit tests, agent tests); widgets are checked by eye in the debug
Widget lab on the emulator (`tools/emu.sh`).

## 4. Widget catalog (all customisable: ink red/blue/cream, gauge style, window length where it applies)
1. **Vitals** (4x2, resizes to 4x3): host + stamp; CPU and RAM numerals with halftone gauges; 60 s dot-matrix
   sparkline under each; footer with Claude, disk, battery.
2. **Vitals XL** (4x4): the above plus per-core halftone columns, top 3 processes (name, CPU, MB), network line.
3. **Pulse** (2x1 / 1x1): one big figure (choose CPU, RAM, GPU, battery, disk) with a one-line sparkline.
4. **Claude** (2x2): giant working count, one dot per open session.
5. **Claude sessions** (4x2): up to 4 rows: project name, working/idle with age, halftone activity bar.
6. **Network** (2x2): download and upload numerals with auto units, dual sparkline.
7. **Power** (2x2): battery halftone ring with percent, plugged state, time left, uptime.
8. **Actions** (4x2): up to 3 allowlisted actions, arm then run, live progress line.
Every widget: honest stale/offline states with "last seen", pair-me poster when unpaired, content descriptions,
exact-size rendering (use the launcher's reported size), bitmap budget respected, redraw at 1 Hz only when the
screen is on and data changed.

## 5. Laptop agent requirements
Everything in section 2, plus: it starts at login without a console window (Run key, LaunchAgent or systemd user
unit), the first run shows the pairing QR, `pocketwatch devices` lists phones and `pocketwatch revoke <id>`
removes one, `pocketwatch pair` shows the QR, all tests in `agent/tests` pass (unittest only), no network exposure
beyond section 2, run output is scrubbed of secret-looking values, lockout and rate limits apply to the
unauthenticated routes, and nothing blocks the stats path.

## 6. Verification
Planned order: protocol tests (agent), unit and layout tests (phone), strict lint, then real rendering on the
emulator (`scripts/dev/emu.sh`) with screenshots read by eye, then a final review pass.
