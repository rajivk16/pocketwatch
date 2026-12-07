# Pocketwatch — design (Material 3 Expressive)

The app and its eight home-screen widgets, rebuilt end to end in Material 3 Expressive (Compose Material3
1.5.0, Google Sans Flex, the 35-shape library, the expressive motion scheme). The engine: discovery and SAS pairing,
the poll loop, arm-then-fire actions, widget scheduling, options per widget (see `ARCHITECTURE.md`).

Values marked **M3** come from the m3-expressive skill references (`tokens.md`, `components/*.md`). Everything
else is a **decision** of this design.

## Concept

**"Your laptop has a heartbeat."** The laptop is shown as one calm Material shape, the *pulse*: a twelve-scallop
cookie, ringed by M3's wavy progress indicator tracing the processor load. The shape stays the same whatever the
verdict (revision 2: one shape per verdict read as too many blob changes); the verdict shows in colour, and the
ring's waves deepen as the load rises, so a busy laptop *looks* busier without the shape changing. Around it,
everything else is calm, contained Material: tonal cards, clear type, one accent role per meaning.

Personality: friendly instrument. Lively when the laptop is busy, still when it sleeps.

## Hero moments (M3: one or two per product)

1. **Live pulse** (Live tab hero; the Vitals XL widget shows the cookie without the ring). Cookie12Sided while the
   laptop answers, a circle while it does not: one gentle morph (slow spatial spring) when it falls asleep or
   wakes. Rotation 1 turn / 72 s at idle down to 1 turn / 24 s flat out: breathing, not spinning. A small beat
   (scale 1.0 to 1.025 and back, fast spatial) per live poll. The load ring is flat at idle and fully wavy from
   50% load, its waves travelling (still when animations are off).
2. **Pairing match.** The four code digits each sit in their own shape, landing one after another; on approval
   the four shapes morph into one circle around a check.

Nothing else gets hero treatment. Actions, lists and settings use stock components with their built-in springs.

### Mood to colour (decision)

| Mood | Fill | Ring |
|---|---|---|
| Calm (idling, cool) | primary container | primary |
| Warm (warm, hard, held back) | tertiary container | tertiary |
| Alert (flat out, hot, memory, battery, repair, locked) | error container | error |
| Ghost (quiet, asleep, off Wi-Fi) | surface container highest | outline |

The verdict headline always reads in `on surface`: the pulse's colour already carries the mood, so the words
never shout in red.

## Themes

Every theme is a full M3 scheme (all 45 roles) generated with Material Color Utilities from a seed and a
scheme variant, in light and dark and at the three M3 contrast levels (standard, medium, high). The
generator is `tools/m3themes.mjs`. It writes `theme/Schemes.kt` and checks contrast: 4.5:1 body, 3:1 large.
Each theme also sets the **roundness** of Google Sans Flex (its `ROND` axis) and a signature shape. M3 says
shapes and type share roundness and should agree, so sharp themes get sharp type.

| Theme | Seed | Variant | ROND | Signature |
|---|---|---|---|---|
| Wallpaper | system (dynamic, Android 12+) | system | 50 | Cookie9Sided |
| Ember | #E4572E | Vibrant | 60 | Sunny |
| Tide | #1F6FEB | Expressive | 40 | Cookie12Sided |
| Fern | #3D8B37 | Tonal spot | 70 | Clover4Leaf |
| Orchid | #9B4DCA | Vibrant | 100 | Flower |
| Saffron | #E0A100 | Fidelity | 50 | VerySunny |
| Lagoon | #00A3A3 | Content | 60 | Puffy |
| Bubblegum | #FF5C9E | Fruit salad | 100 | Heart |
| Nebula | #5B3FD6 | Rainbow | 80 | SoftBurst |
| Graphite | #5F6B7A | Monochrome | 0 | Square |

Appearance: System, Light or Dark. Contrast: Standard, Medium or High. Each widget follows the app's theme, or
keeps one of its own.

## Type

Google Sans Flex (OFL), variable, with `wght`, `wdth`, `opsz` and `ROND` kept, subset to Latin. Google Sans Code
for addresses, output and run logs only. Figures are always tabular (`tnum`).

**Three weights, everywhere** (app and widgets): 400 to read, 500 for labels and titles, 600 for figures and
emphasis. M3's "emphasized" slots step up one weight, never past 600.

**One size ladder** on a 4 dp baseline (sp, line height in brackets):

| Role | App slot | Size | Weight | Tracking |
|---|---|---|---|---|
| Verdict, screen headlines | headline large / medium | 28 (36), 24 (32) | 500 | -0.01 em |
| Section and card titles | title large / medium | 22 (28), 16 (24) | 500 | 0 |
| Body | body large / medium / small | 16 (24), 14 (20), 12 (16) | 400 | 0 (12: +0.01 em) |
| Labels | label large / medium | 14 (20), 12 (16) | 500 | +0.005 / +0.02 em |
| Hero figure | figure 56 | 56 | 500 | -0.02 em |
| Card figures | figure 36 / 28 | 36, 28 | 600 | -0.02 em |

Body tracking is zero: M3's stock +0.25 to +0.5 sp reads as spaced-out in Google Sans Flex. Display and
headline sit at a large optical size. Each step down shrinks in size *and* weight. Widgets use the same three
weights: titles 14/500, headlines that size to fit 13 to 20/500, labels 12/500, values 12/600, figures 600.

## Shape

M3 corner scale: cards are 28 (extra large), the hero is 48 (extra extra large), reading cards are 24 inside a
section, and chips and buttons are full. Optical nesting (M3): inner = outer − padding.

A small shape vocabulary (revision 2): the **cookie** is the pulse and the Claude count, the **circle** is every
icon badge and resting state, the rounded **square** marks problems (re-pair, locked, new certificate). Theme
cards show a swatch disc of the theme's three accents, as Android's colour picker does. No flowers, suns or
bursts.

## One surface (revision 3: the print discipline in Material)

The v5.1 print app read well because of a few rules, not its style; revision 3 keeps the rules and speaks
Material 3 Expressive:

- **One surface.** A widget, and each section of a tab, is one surface. Parts are set apart by space and M3
  dividers (outline variant, 1 dp), never by boxes inside boxes. Widgets: a divider under the header, a vertical
  divider between columns, a footer line of text ("Claude 2 of 5 · Disk 58% · Bat 84%") instead of chips.
- **Numerals take the room.** A column is label, numeral (as large as width and height allow), one gauge, a detail
  line; a sparkline joins beside the numeral when the column is wide. Columns take their natural height so a tall
  widget keeps the numeral under its label and gives the spare room to the space above the footer.
- **One gauge.** The M3 linear progress indicator (track, gap, stop dot) under every figure. The ring stays an
  option (gauge: ring).
- **Wavy means working** (decision). A gauge waves only for activity: processor or GPU past half, a working
  Claude session, a battery taking charge. Fill levels (disk, a full battery) stay flat. The app's load bars ramp
  the wave in between 40% and 60%.
- **Ledgers.** Secondary readings are rows (label left, value right, slim bar under), sensors and processes are
  tables with dividers, processes numbered 01, 02, 03 in the accent.
- **One colour block per page.** Live closes with Claude Code in tertiary container; everything else is surface.
- **Margins.** Widgets: 14 dp small, 16 dp, 20 dp from 300x170. The Live tab: 24 dp sides, 28 dp around dividers.

### Glass pill (navigation)

The bottom navigation is a floating frosted pill (M3 Expressive floating toolbar idiom), not a bar:

- 64 dp tall, full round, 16 dp above the gesture bar, content scrolling under it (lists keep 136 dp of room).
- Frost: the content under the pill drawn again, blurred 16 dp (Android 12 and up), on the surface colour, under a
  surface-container-high tint at 86% (97% without blur): the frost is a hint, never at the cost of legibility. An
  outline-variant edge defines the pill in every theme, with light on its top and a sheen on the upper half.
- The selected destination shows its filled symbol and label in a **primary** indicator (on primary, 4.5:1 or more
  by M3 pairing); the others show outlined symbols in on-surface. The indicator is 44 dp tall and floats with an
  even 10 dp gap to the pill's edge on every side, corners concentric; it never touches the edge.
- Every item is a 48 dp target; press feedback is a squeeze to 90% (no ripple spilling past the indicator).
- The indicator moves like liquid: the leading edge on the fast spatial spring, the trailing edge on the default
  spatial spring, so it stretches across and settles.
- The open destination always takes the longest label's width, so the pill never resizes as you switch.
- Built for the frame budget: each item's opening is one animated value read while measuring, the indicator is
  drawn from two animated index positions read while drawing (leading edge fast spatial, trailing edge spring
  0.8 / 500), so a switch costs no recomposition.
- Wide windows keep the navigation rail.

### Tab switch

M3's top-level transition, a fade-through, on layers only: the old tab fades out on fast effects, the new one fades
in on default effects and settles up from 96% on default spatial. Tabs stay built once opened (the rest are warmed
up 0.7 s after launch), so nothing is built in the frame you tap and each keeps its scroll position. A tab off show
is paused (no idle motion), frozen (its last reading, no recomposition), hidden from screen readers and closed to
touch. Live's first-show stagger therefore plays once per launch.

## Colour roles

Body is `surface`, navigation is `surface container` (M3). Primary is the most important action and live data.
Tertiary marks Claude sessions and AI actions. Error is trouble only. Health in diagnostics: good = primary,
warn = tertiary, bad = error.

## Motion (motion brief)

- Scheme: **expressive** product-wide (M3 recommendation). Springs only. No hand-authored durations except the
  4 s arm drain (a fixed time window) and the idle rotation (a constant speed).
- Spatial springs move, resize, rotate and re-corner things. Effects springs carry colour and opacity: no
  overshoot, ever (M3).
- Tab change: content slides 48 dp in the travel direction on default spatial, crossfades on default effects.
- Numbers count with a fast spatial spring; colour changes use default effects.
- Button press: M3 shape morph (round to squarer) via stock components.
- Arm: the action button morphs from round to square, turns error-container, and a 4 s linear wavy line drains
  across it.
- Stagger: **decision** 40 ms between reading cards on first show, capped at 6 items.
- Stagger (revision 3): Live sections rise 24 dp and fade in, 50 ms apart, the first time only.
- Still: section labels and diagnostics text never move except on tab change; the glass pill only moves its
  indicator.
- Reduced motion (system animator scale 0): no idle rotation, no beat, morphs jump to their end state, and
  content appears without sliding.

## Widgets

Bitmaps still, painted by the new `widget.m3` kit from a pure display list, so change detection, pacing, tap
targets and sizing are unchanged. Every widget has a 24 dp surface-container card (or the launcher's radius on
Android 12+), and inner shapes follow inner = outer − padding. Each widget leads with a large tabular numeral,
uses a ring or wavy ring for its gauge and a filled spline for its sparkline, and carries a shape badge with a
Material Symbol. Day and night follow the system.
Options: accent (primary, secondary, tertiary), gauge (ring, wavy, bar), figure, window, density and theme.

### What each widget shows (revision 2: more information, placed to fill the card)

- **Vitals**: every tile shows its level (a ring when it fits, otherwise a slim bar) and, from about 38 dp of
  room, a detail line under the figure (clock and temperature; memory in use). The 2x1 rows gain a level bar.
- **Pulse**: the figure, its sub line and the window's average and peak ("Avg 35% · peak 54%", from 150 dp tall).
  Wide cards put the lines on the bottom edge and let the trace fill the whole right side.
- **Claude**: with session names, the list replaces the dots: beside the count from 300 dp wide, under it from
  about 100 dp of height. Dots only where they fit inside the card.
- **Power**: on wide cards the state is a headline and the rest a two-column grid (time left, draw, health,
  uptime) beside a smaller ring.
- **Vitals XL**: the pulse cookie, slim pill columns for the cores, and (revision 3) a grid of readings in one tile:
  processor temperature, fan rpm, package power, battery (time left when it fits), down, up, disk and uptime, four
  a row at 360 dp, every value at one size. The hero lede gives the clock; when the grid has no room (a small
  widget) it gives clock and temperature instead. The GPU tile shows its temperature and draw under the figure.
  At 360x400 the grid's second row outranks the processes, which return on a taller widget. The verdict is in
  plain ink, as in the app; hot values (85 C and up, battery at 15% or under unplugged) turn the error colour.

## What's unusual leads (Live, revision 4)

The owner opens Live for four reasons at once: a full glance, why it is hot or slow, whether it is reachable, and
whether Claude is done. So Live is ordered by what needs a person, and calm when nothing does:

1. **Status line**: live or not, the route (Wi-Fi or Tailscale), the battery. One line, never a card.
2. **Needs a look**: one card per concern, only while a rule fires (`ui/state/Attention.kt`), most urgent first:
   battery low (≤ 15 % unplugged), running hot (CPU ≥ 85 °C), GPU throttling (thermal or power-brake reasons,
   not an ordinary power cap), GPU hot (≥ 83 °C), memory full (≥ 90 %), a drive full (≥ 90 %), CPU busy
   (≥ 85 % for 30 s, so a compile spike raises nothing). Each card names the likely cause (the busiest process,
   the throttle reason, the fullest drive) and carries a two-minute spark.
3. **Claude**: who is working, who finished and when.
4. **At a glance**: every reading in a fixed order (CPU, RAM, GPU, CPU °C, fans, drive, ↓, ↑, battery, uptime), so
   muscle memory works. Every tile opens its detail screen.

Thresholds are decisions, not M3 values; they live in `Attention` and `AlertTracker` as named constants.

## Haptics

A small vocabulary, never decoration: every feel answers something the person did or is waiting for
(`core/HapticPlan.kt`).

| Feel | When | Composed (motors that support it) | Fallback |
|---|---|---|---|
| Tick | tab, segment, chip moved | TICK 0.5 | SEGMENT_TICK (34+), CLOCK_TICK |
| Confirm | an action started, a phone was approved | CLICK 1.0 | CONFIRM (30+), VIRTUAL_KEY |
| Reject | a run failed, pairing denied | THUD 0.8 | REJECT (30+), LONG_PRESS |
| Threshold | an action is armed | QUICK_RISE 0.5 | GESTURE_THRESHOLD_ACTIVATE (34+), CONTEXT_CLICK |
| Texture | a finger crosses a chart bucket / the peak | LOW_TICK 0.4 / CLICK 0.7 | SEGMENT_FREQUENT_TICK / SEGMENT_TICK |
| Arrival | Claude finished while Live is open | SLOW_RISE 0.6, then CLICK 1.0 after 40 ms | CONFIRM |

A motor that supports only some of a feel's primitives gets the fallback, never half an effect. The system's
touch-feedback switch and the app's own switch (Laptop tab) both silence everything.

## Alerts

Fired once per episode by `ui/state/AlertTracker.kt` while live polling runs (a widget is placed or the app is
open): running hot (≥ 85 °C, re-arms below 80 °C), battery low (≤ 15 % unplugged, re-arms when plugged or above
20 %), Claude finished (worked ≥ 30 s, then idle 60 s: the agent's "working" means the transcript changed in the
last 20 s, so a long build can look idle), offline (no answer for 2 minutes after being live; off by default,
because a laptop that sleeps every evening is normal). Each kind has its own switch and channel. While a Claude
session works, the live notification says so ("Claude · working 6 min"), promoted to a status-bar chip on
Android 16+.
