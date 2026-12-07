# Phone architecture (v3: Phase A foundation, Phase B widgets, Phase C app)

The Android app in `android/` is plain Kotlin with no third-party runtime dependencies. This document maps
the packages, the data flow, the threading model, and the two most common changes (adding a protocol field,
running the tests). The protocol itself is in `SPEC.md` section 2; the look is in `DESIGN.md`.

## Package map

Dependencies point inward only: a package may use the ones above it in this list, never below.

| Package | Android? | What lives there |
|---|---|---|
| `core` | no | `Json`/`JsonReader` (bounded parser), `RingBuffer`, `Format` (rates, sizes, durations, ages), `Clock`, `Sleeper`/`WakeableSleeper`, `Digest` (SHA-256, hex, base64url), `Untrusted` (clamp and clean helpers) |
| `model` | no | `Stats` + `StatsParser`, `ActionInfo`/`Run` + `ActionsParser`, `PairedLaptop`, `PairingOffer`, `Hello`, `Device` + `LaptopParser`, `LaptopState`, `PollOutcome`, `Environment`, `StateSnapshot`, `LaptopStates` (the pure state machine) |
| `net` | `Discovery`/`NsdBrowser` only | `Transport` + `HttpsTransport` (pinned TLS, bounded reads), `PinnedTls`, `Agent` + `AgentClient` (typed `Reply`), `CredentialSource`/`CredentialStore` (implemented by `data`), `PairingLink` (QR fallback) + `LanAddress`, `Sas`, `PairingFlow`, `OfferParser` (TXT to verified offer), `Discovery` + `NsdBrowser` (NSD, API 34 split), `AddressProbe` + `TlsCertificateCapture` (pair by address) |
| `data` | `Vault`, `Prefs` | `Vault` (Keystore AES-GCM), `Prefs` (pairing details and caches, same keys as v2.1 plus `alt_host`; implements `PairingPrefs`), `PairingStore` (the only writer of pairing state: prefs and repository together), `LaptopRepository` (single source of truth), `ConnectionLog` (last poll, latency, misses, last rediscovery; for diagnostics, no secrets) |
| `service` | yes | `Poller` (pure poll loop step), `ActionRunner` (pure run follower), `LiveService` (foreground glue), `BootReceiver` |
| `widget.kit` | no | the Print kit: `Ink`/`Inks`/`Face`, display-list primitives (`Box`, `Fill`, `Edge`, `Glyphs`, `Dots`, `Element`, `DisplayList`), `TextMeasurer` + `Typesetter`, `Marks` (numeral with plate and scaled unit, stamp, rules, button, poster with picture), `Halftone` (gauge, sparkline, ring, cores, activity, poster field, v4 load tint and tone raster), `Art` (v4 pictures in dots) and `Finish` (barcode, perforation, crop and registration marks), `Spark` (bucketing and ranges); `Line` primitive; elements may `overprint` (multiply layer, API 29+) |
| `widget.layout` | no | `Kind` (the eight widgets), `Scene`/`Frame`/`Env`, `Flow` (band allocator), `Page` (chrome and state inks), `Stamps`/`Posters`, one `*Layout` per widget, `Readings`, `Samples`, `Sizing`, `Word`/`Words` |
| `widget.options` | `PrefsKeyValue` only | `WidgetOptions` + `OptionKey` (the option schema), `OptionStore` (per widget id, migrates the v2.1 looks) |
| `widget` | yes | `WidgetCatalog` (Kind to provider, titles), `PrintRenderer` (compose + bitmap), `Painter`/`PaintMeasurer`/`Typefaces`, `ResWords`, `WidgetUpdater` + `RenderGate` (scheduling), `WidgetViews` (RemoteViews, sizes, tap targets), `Previews` (picker previews) |
| `ui.state` | no | the app's pure view-state: `Statuses` (stamp status), `TabState`, `PairingModel` (pairing state machine), `LiveModels`, `GalleryModel` + `OptionSheet`, `ActionsModels`, `LaptopModels` (diagnostics, devices), v4 `Conditions` (the Live verdict), `Figures` (numeral and unit parts), `Shelves` (gallery filter) |
| `ui.print` | yes | the app's print views: `PrintView`/`GaugeView` (kit elements painted by the widget `Painter`; `Prints` builds them), `NumeralView` (tabular, units), `PlateText` (display text with a plate), `ProofFrame` (crop marks), `StampView`, `PlateButton`, `TabBar`, `Column` |
| `ui.screens` | yes | `Screen`/`Host`, `AppShell`, `LiveScreen`, `WidgetsScreen` + `OptionSheetView` + `OptionsPanel` + `PreviewPrinter`, `ActionsScreen`, `LaptopScreen`, `ConfirmDialog`, `PairingScreen` + `PairingController`, `Blocks` (reading cell, section head, poster) |
| `ui` | yes | `Motion` (all animation and haptics), `Insets` (edge-to-edge), `NetworkWatch`, `Copy` (shared words), `DebugHooks` (debug source set; a no-op copy in `release`) |
| root `io.github.rajivk16.pocketwatch` | yes | `PocketwatchApp` + `AppGraph` (composition root), `Widgets` (the eight thin providers), `WidgetConfigActivity` (Print setup), `Actions`/`ActionReceiver`, `ActionArm`, `MainActivity` (wiring only) |
| `lab` (debug only) | yes | `LabActivity`, the Widget lab |

The widget providers and `MainActivity` keep their v2.1 class names on purpose: placed widgets and launcher
shortcuts are bound to those names, so moving them would break the owner's home screen on upgrade.

## Data flow

```
                 mDNS (_pocketwatch._tcp)                       HTTPS, pinned cert, X-Token
 laptop agent  ---------------------------->  Discovery          laptop agent
      ^                                         | refind(fp)          ^
      |                                         v                     |
      |                                    PairingStore.updateAddress |
      |                                         |                     |
      |      PairingFlow (offer, SAS) ------>   |      Transport <----+---- AgentClient (Reply<T>)
      |      PairingLink (QR) ------------> PairingStore                         ^
      |                                      |       \                           |
      |                                      v        v                          |
      |                                    Prefs   LaptopRepository  <---- Poller.step()  (poll thread)
      |                                  (+Vault)     |   ^                 ActionRunner  (run thread)
      |                                               |   |
      |                       listeners, main thread  v   | view() snapshots
      +------------------------------------  LiveService -> WidgetUpdater (render thread) -> providers
                                             MainActivity, WidgetConfigActivity (tick reads view())
```

1. `LiveService` runs `Poller.step()` in a loop on its poll thread. A step looks at the conditions (paired,
   screen, Wi-Fi), asks `AgentClient.stats()`, and hands the outcome to `LaptopRepository.applyPoll`.
2. The repository runs the pure `LaptopStates.next` transition, appends history on success, and notifies
   listeners on the main thread with an immutable `LaptopView`.
3. `LiveService` listens and asks the `WidgetUpdater` for a print (see "Widget system"). Activities read
   `repository.view()` on their one-second tick.
4. Pairing (QR or discovery) and forgetting go through `PairingStore`, which writes `Prefs` and resets the
   repository in one place, so the state is `CONNECTING` after pairing and only a successful poll makes it
   `LIVE`.

## Poll policy (`service.Poller`)

| Situation | Action | Next step in |
|---|---|---|
| not paired | state `UNPAIRED` | 30 s (or a wake) |
| screen off | nothing (state kept) | 60 s (or a wake: screen on) |
| off Wi-Fi, no remote address | state `NO_WIFI` | 60 s (or a wake: network change) |
| poll OK on the LAN address | state `LIVE`, history, actions every 5 min, `/hello` every 10 min | 1 s |
| poll OK through the remote address | state `LIVE` (route `REMOTE`: stamp "Live · remote") | 2 s while a screen holds interest, else 15 s |
| unreachable / bad reply | state `OFFLINE`; rediscovery (on Wi-Fi only) after every 3rd failure in a row | 3 s, 6 s, then 10 s |
| certificate mismatch | state `CERT_CHANGED`; rediscovery as above (DHCP may have given our IP away) | 10 s |
| 401 / 429 | `UNAUTHORIZED` / `LOCKED` | 10 s |

**Two addresses (`model.Route`).** The paired laptop has its LAN address and, optionally, an alternate one
(`PairedLaptop.alternate`, normally its Tailscale address in 100.64.0.0/10, same port, same pinned
certificate). On Wi-Fi a step asks LAN first and, when that gives no definite answer (unreachable, bad reply, or
another certificate: a foreign network can reuse the home address), the alternate; off Wi-Fi it asks only the
alternate. A refusal (401/429) is final for the step. When both fail, the most useful reply is reported
(answer > refusal > silence > other certificate), so a foreign device on the old LAN address never shows "pair
again" while the laptop is merely unreachable. The answering route is tried first next time and becomes
`Agent.route`, so actions, devices and `/hello` follow it; a network change starts from LAN again, and on
Wi-Fi LAN is retried first every 60 s. If on Wi-Fi only the alternate answers, one rediscovery looks for a new
LAN address. The route is recorded in `StateSnapshot.route` and `ConnectionLog` (`lastRoute`, `lastHost`), so
the stamp says "Live · remote", widgets print "Remote · 42 ms", and the Laptop tab's diagnostics say "Answered via
Tailscale · 100.x.y.z" with the round trip.

**Learning the alternate.** `/hello` lists the laptop's Tailscale addresses in `alt` (SPEC section 2). The
poller reads `/hello` on the first live poll and every 10 minutes and hands it to `PairingStore.learn`, which
stores the first valid Tailscale address (`LanAddress.isTailnetIpv4`, canonical octets, no leading zeros) when
the hello is from the paired certificate; an empty list never removes a stored address. The Laptop tab's
**Remote address** field writes through `PairingStore.setAlternate` (any private or Tailscale IPv4, blank
removes) and then checks `/hello` there. `Prefs` keeps it under the new key `alt_host`; every older key is
unchanged.

A network change resets the backoff and wakes the loop for an immediate poll. The service runs while a
widget is placed or a screen of the app is visible (`LaptopRepository.acquireInterest`), and stops itself
otherwise. `BootReceiver` restarts it after a reboot and after an app update.

## Threading model

- `LaptopRepository`: every mutation holds one lock; `view()` returns an immutable snapshot; listeners are
  called through the injected `Poster` (the main thread in the app, inline in tests), outside the lock.
- `RingBuffer`: internally synchronized.
- `Poller`: owned by the single poll thread; `onNetworkChanged()` is the only cross-thread entry (volatile flag).
- `ActionRunner`: one run at a time; the service calls it on a short-lived worker thread.
- `Discovery` / `NsdBrowser`: main thread only, callbacks on the main thread.
- `PairingFlow`, `AgentClient`, `HttpsTransport`: blocking; never call on the main thread.
- `Prefs`: SharedPreferences (thread-safe); the decrypted token is cached in a volatile field.

## Adding a field to the protocol

1. Agent: add it to `/stats` (agent tests).
2. `model/Stats.kt`: add an optional property with a default (`null` or empty), so older agents still parse.
3. `model/StatsParser.kt`: read it with the `Json.Obj` accessors and bound it with `Untrusted.clamp`/`text`
   and a named constant for every limit. Lists: `take(MAX_...)`.
4. `StatsParserTest`: extend the v3 body, add an out-of-range case; the fuzz test then covers it.
5. If it needs history, add a `RingBuffer` to `LaptopRepository` and a list to `History`.
6. Display it with a `Format` helper (add one with a table-driven test if none fits).

## Tests

JVM unit tests only (JUnit 4; Robolectric does not run on this machine). Everything with logic is pure
Kotlin behind small interfaces (`Transport`, `CredentialSource`, `Clock`, `Sleeper`, `Poster`), so it is
tested with fakes in `src/test`.

```
cd android
./gradlew.bat --no-daemon --console=plain testDebugUnitTest          # fast loop
./gradlew.bat --no-daemon --console=plain lintRelease testDebugUnitTest assembleRelease   # the gate
```

Warnings are errors for both Kotlin and lint. The lint report is `app/build/reports/lint-results-release.txt`.

## Widget system (Phase B)

A widget is a pure function: `Kind.compose(Scene(view, options, armedId), Frame(w, h dp), Env(measurer, words,
now, clockText))` returns a `DisplayList` of positioned primitives in dp (no Android types), and one `Painter`
turns any display list into pixels. Everything visual is therefore tested on the JVM with `FixedMeasurer` and
the real `strings_widget.xml` (`XmlWords`).

- **Adaptive layout.** Each layout lists its vertical bands (`Band`: min, max, priority, gap, slack, group) and
  `Flow.stack` drops the lowest priorities until the rest fit, grows bands toward their maximum, then spreads
  what is left as balanced gaps, so a taller widget gets more content (sparklines, detail rows, cores,
  processes, sessions) and never an empty band. Width breakpoints switch compositions (columns or stacked,
  numeral beside or above, strip or list). Each layout's KDoc lists its breakpoints.
- **States.** `Page.needsPoster` (no reading, or re-pair needed) prints a poster for the state; a reading that is
  not live prints in muted inks over ghost plates with a red stamp ("ASLEEP, SEEN 4:21"). Missing optional
  fields drop their element; numbers are never invented (`Readings.NONE`).
- **Words.** Every printed or spoken word is a `Word`, text in `res/values/strings_widget.xml` as `pw_<name>`;
  `ResWords` maps them (one `when`, shrinker-safe); `WordsTest` keeps enum and XML in step.
- **Scheduling.** `WidgetUpdater` owns one render thread for the process. `request()` is paced by `RenderGate` to
  one pass a second (`urgent` for taps); a pass composes every placed widget and prints only those whose display
  list differs from the last print (display lists are data classes, so equality is the change detector); with
  the screen off nothing is printed. Providers call `printNow(ids)` from `onUpdate`/resizes under `goAsync()`,
  so a widget is re-printed from the repository after process death. Bitmaps are sized from the launcher's
  exact size (`WidgetViews.frame`: the API 31+ size list, else min/max by orientation) and capped by
  `Sizing.budget` (a third of the RemoteViews limit, at most 1 M pixels), then recycled after the update.
- **Tap targets.** A display list's `Target`s (Actions buttons) become padded cells over the print in
  `widget_print.xml`, so the tap areas match the drawn buttons at every size.
- **Options.** `Kind.options` is the schema; `WidgetConfigActivity` builds one chip row per `OptionKey` and
  previews with the same renderer at the placed size. `OptionStore` keeps them per widget id and migrates the
  v2.1 `looks` file on first read.
- **Picker previews.** Android 15+: `Previews.publishIfNeeded` (app start, once per install/update and
  `REVISION`) calls `setWidgetPreview` with a sample print of every provider. Older: `previewImage` PNGs in
  `drawable-nodpi`, rendered by the Widget lab (`adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.lab.LabActivity --ez
  export true`, then pull `Android/data/io.github.rajivk16.pocketwatch/files/previews`). Re-export them when the look changes.
- **Widget lab** (debug builds): every kind at a matrix of sizes and states from `Samples`; filter with extras
  `kind`, `state`, `size` (comma lists) and `ink`, `gauge`, `figure`, `window`, `density`.

### Reusing the renderer in app screens (Phase C)

`AppGraph.renderer.compose(kind, Scene(view, options, armedId), frame, now)` then `renderer.bitmap(dl,
density)` (thread-safe; serialises on its painter). `WidgetCatalog.entries` lists the widgets with titles and
blurbs, `WidgetCatalog.pin(ctx, entry)` asks the launcher to place one, `Kind.preview` is each widget's
showcase size and `Samples.view(state, now)` gives sample data. Display lists can also be painted directly on
a custom view's canvas by a `Painter`. Ink constants live in `widget.kit.Ink`.

## Notes for Phase B (widgets) and Phase C (UI)

- Widgets render from `LaptopView` only (`stats`, `state`, `snapshot.sinceLiveMs(now)`, `history`, `actions`, `run`).
  `stats` can be null in any state except `LIVE`.
- `CONNECTING` exists so a fresh pairing never claims to be live; give it a designed state.
- Units: `*_kbps` are SI kilobits/s, `*_mbps` and `*_mb` are MiB; use `Format.rateFromKbps`,
  `Format.rateFromMBps`, `Format.megabytes`.
- Discovery pairing: `AppGraph.discovery.browse { offers -> }` then `AppGraph.pairingFlow().run(offer, name,
  onCode)` on a worker thread; show the code it reports, handle every `PairingResult`. The flow is protocol v3
  (SPEC section 2): pinned `GET /hello` (v < 3 ends in `AgentOutdated`), `POST /pair/request` with only
  `commit = sha256(n)`, `POST /pair/reveal` with `n` once the laptop has sent its `nl`, then our own
  `Sas.code(sha256(presented certificate), n, nl)` must equal the laptop's reply before anything is shown.
- Screens call `repository.acquireInterest()` in `onResume` and `releaseInterest()` in `onPause`, then
  `LiveService.start`, so the app gets live data even with no widget placed.
- The arm-then-fire rule for actions is `ActionArm` (4 s window); keep using it from new surfaces.

## App screens (Phase C)

`MainActivity` is the only activity (plus Print setup). It shows `PairingScreen` until a laptop is paired, then
`AppShell`; it holds the repository's interest while visible (`acquireInterest` in `onResume`, then
`LiveService.start`), routes pairing links, the local network permission result and back. Every screen maps
`LaptopView` through a pure model in `ui.state` and binds the result; activities decide nothing.

- **Shell.** Masthead (laptop name, status stamp from `Statuses`), the four tab screens built once and kept,
  the print `TabBar` (a red plate slides to the active tab). It re-renders the showing screen on each repository
  change and once a second. `TabState` gives the slide direction and "back goes to Live". Landscape drops the
  masthead kicker.
- **Status.** `Statuses.of(view, now)`: LIVE only while a reading is under 6 s old; OFFLINE is STALE for its
  first minute, then ASLEEP; NO_WIFI is OFF_WIFI; refusals and other certificates are REPAIR. Numbers that are
  not fresh print muted over ghost plates, and the stamp turns red with the age.
- **Live (v4).** `Conditions.of(stats, status)` gives the hero verdict and its mood; the hero prints it as
  `PlateText` over a load tint of the processor history (or the state's `Art` picture and one button). `LiveModels`
  feeds six `ReadingCell`s (tabular numerals with `Figures` parts, gauge or small trace, one detail line bound by
  `Copy.unbreak`), then numbered `Section`s: cores and facts, network trace, processes table, Claude sessions,
  and the fingerprint barcode. No reading (or re-pair needed) prints a poster with the state's picture.
- **Widgets.** `GalleryModel` (placed counts from `AppWidgetManager`, options per kind) and live previews from
  `PreviewPrinter` (one worker thread; keyed requests coalesce; live data re-printed at most every 2 s, samples
  otherwise). Customise opens `OptionSheetView` (`OptionSheet` + `OptionsPanel`); Save stores
  `OptionStore.saveDefaults(kind)`, which Print setup starts from for a new widget (`OptionStore.forWidget`).
- **Actions.** `ActionsModels`: READY, ARMED (red, "Tap again to run", a 4 s line drains across the face),
  STARTING, RUNNING, WAIT (one run at a time), OFFLINE; the run panel shows the progress line, the output tail
  and Cancel. Arming is `ActionArm`, firing is `LiveService.runAction`; the phone only sends an action id.
- **Laptop.** Name, certificate stamp, address, protocol (`GET /hello`), Find laptop again (`AppGraph.refind`,
  logged to `ConnectionLog`), Pair again, diagnostics (`LaptopModels.diagnostics`: each line with a health ink,
  plus one piece of advice), devices (`GET /devices`) with a confirmed Forget (`POST /forget`).
- **Print views** reuse the widget kit: `PrintView` paints kit elements with the widget `Painter` (clipped to
  itself, since page containers do not clip children so plates can overhang).

### Pairing state machine (`ui.state.PairingModel`)

Pure: `model.on(event)` returns the next model and one effect (`Start(offer)`, `Cancel`, `Done`) that
`PairingController` carries out (discovery browse, the blocking `PairingFlow` on a worker thread, a cancel flag
per attempt so a late result of a replaced attempt is dropped, except `Approved`: the token is stored, so
`PairingModel.delivers` lets it through and the model goes to Paired from any phase). `screen()` derives what
to show:

```
Browsing --(Pair, a laptop selected)--> Asking --(Code)--> Confirming --(Approved)--> Paired --> app
   ^                                      |                    |
   |                                      +---(any failure)----+--> Failed(failure, codes) --(Retry)--> Asking
   +--------------(Back or Cancelled)-----+--------------------+--------(Back)---+
Browsing shows: AskPermission | PermissionRefused | OffWifi | Looking(slow after 12 s) | Found(offers, selected)
```

Every `PairingResult` has its own `PairFailure` and message (Denied, Expired, TimedOut, CodeMismatch with both
codes, Busy, RateLimited (no retry button), Unreachable, AgentOutdated ("Update the laptop agent", no retry
button), store failure, other). Off Wi-Fi recovers by itself.

Lifecycle: `MainActivity.onPause` calls `PairingController.pause()`, which only stops discovery; a pairing in
flight keeps running in the background (it is bounded by the laptop's 90 s), so on return the screen shows its
phase, the code counting down from `Confirming.sinceMs` (elapsed realtime). Back/Cancel in the model, Close,
leaving for the app and `onDestroy` call `destroy()`, which cancels the flow and the pending "leave for the app"
callback. Each new browse first clears the discovered list (`Offers(emptyList())`), so laptops that vanished
while paused are not listed; laptops added by address stay.
Manual offers (pair by address, the debug injector) join the list first and selected. With exactly one laptop
in view it is preselected; Pair still needs the tap.

### Pair by address

`AddressProbe`: a TLS handshake whose trust manager records the presented certificate and then refuses it (so
nothing is sent over that connection), then `GET /hello` pinned to exactly that certificate; `fp` (and `cert`
when sent) must match; the result is a normal `PairingOffer` for the SAS flow (a v2 agent is still found, and the flow
then reports `AgentOutdated`). The code comparison on the laptop is the authentication. Addresses with
leading-zero octets (`010.1.1.1`, octal to some resolvers) are refused everywhere (`LanAddress`).

### Debug-only hooks (`src/debug/.../ui/DebugHooks.kt`; release has a no-op copy)

```
adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --es offer_host 10.0.2.2 --ei offer_port 8771   # probe a real agent
adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --ez fake_offer true --es fake_result Denied    # a failure screen
adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --ez fake_offer true --es fake_result Outdated  # "Update the laptop agent"
```

For an end-to-end test run a throwaway agent with its own state: `PW_HOME=<temp> PW_APPROVE=auto
PW_ACTIONS=<harmless actions.json> PW_CLAUDE_CMD=<stand-in command> pocketwatch start --port 8771`. Never fire
actions or Forget against your real agent from a test device.
