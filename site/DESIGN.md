# Pocketwatch site: design

## Brief

- Subject: Pocketwatch, a free, open-source Android app plus a small laptop agent (Windows, macOS, Linux).
- Audience: developers and power users with a laptop that runs hot or runs Claude Code for long stretches.
- Job: understand it in 10 seconds, trust it (open source, local, audited), install it in 3 minutes.
- Assets: the app's own fonts (Google Sans Flex, Google Sans Code, OFL), its pocket-watch icon (indigo #3A2E9E,
  peach #FFB59D), and real screenshots of the release build paired with a demo agent (hostname and Claude
  project names are sample values; the UI, readings and layout are real).
- Assumptions: the domain is the Vercel default until the owner picks one; download links point at the GitHub
  release `latest`.

## Concepts

| | Idea | Anchor | Signature | O/F/Fe/P |
|---|---|---|---|---|
| A. Name | The page is a pocket watch at night: one 24-hour dial, and scrolling winds you through a laptop's day | the name, and the app's 24 h history you scrub with a finger | a lume hand sweeps the dial as you scroll; the readout ticks to each moment of the day | 4 / 5 / 4 / 2 |
| B. Material | An exploded watch movement: agent, TLS, pairing code and widgets laid out as parts, assembled on scroll | watchmaking | parts fly into a movement | 3 / 3 / 3 / 3 |
| C. Formal | Everything ticks: motion only in discrete steps, like a second hand and the app's haptic ticks | the app's TICK haptic | counters and hands step, never glide | 4 / 4 / 5 / 3 |

Pick A. Borrow C for the motion verb.

## Concept card

```
Idea:        A pocket watch for your laptop: the page is a 24-hour dial you scroll through.
Metaphor:    a watch at night: dial, hands, luminous paint (lume), the engraved caseback.
Signature:   "A day on the dial": a sticky dial draws one sample laptop day as a radial trace while a lume hand
             sweeps it with scroll; the readout ticks to the moment under the hand (animejs onScroll scrub,
             svg.createDrawable). It is the app's finger-scrub, done with scroll.
Emotion:     calm precision: a well-made instrument in a dark room.
Motion verb: tick and settle: hands and numbers advance in steps; things arrive with a short spring settle
             (an escapement's recoil), never a long glide.
Screenshot:  the dark dial with its peach trace, the hand at 14:10, "Claude finished in api-server".
```

Idle: the hero dial keeps the visitor's real local time; the seconds hand ticks once a second (one Anime.js
timer; paused off screen and under reduced motion).

## System

Palette (watch at night):

| Role | Hex | Use |
|---|---|---|
| ground (dial) | #0E0C21 | page |
| raised (case) | #17143A | panels, the stage |
| ink (enamel) | #F3F0FF | text |
| muted | #A9A3CF | secondary text (AA on ground and raised) |
| line | rgba(243,240,255,.14) | hairlines, dial ticks |
| accent (lume) | #FFB59D | hands, the trace, primary buttons, focus ring |
| indigo (brand) | #3A2E9E | selection, the caseback field |
| hot | #FF8A7A | only for "running hot" moments in the day |

Type: Google Sans Flex for everything (display 600 to 700 with ROND 0; UI 450; hover rounds the corners with the
ROND axis), Google Sans Code for commands, checksums and the dial's numerals. Display tracking -0.035em, leading
0.92. Body 17 px / 1.55. Tabular figures for every number.

Grid: 12 columns, 24 px gutter, max 1280 px, side margin clamp(20px, 5vw, 72px). Radius rule: 8 px for code and
small UI, full round for buttons and the dial; panels 28 px.

Motion: house ease `out(4)` for travel, `spring({ bounce: .25 })` for the settle; hands step with `steps(n)`;
durations 220 ms (small), 600 ms (reveals), 900 ms (hero). Stagger 60 ms. Scroll scrub `sync: .2`.

## Composition

```
HERO        [ headline 7 cols, sub, 2 CTAs ] [ live dial 5 cols, phone screenshot tucked over its edge ]
DAY         sticky full-bleed stage: big dial centre, readout left, hour annotations around the rim (400vh)
UNUSUAL     offset pair: phone left (live), text right; then text left, two small screens right (glance, scrub)
CLAUDE      wide band: claude screenshot + widget crop + the "working 12 min" notification line as text
STEPS       3 columns as a real sequence (install, phone, pair) with the pairing-code screen
CASEBACK    indigo field, engraved ring of text around a list of facts (security)
PROMPT      the Claude Code prompt in a code panel with Copy
DOWNLOAD    APK button + per-OS one-liners (tabs) + SHA-256 table
FOOTER      huge wordmark, links, MIT
```

Pages: home, /setup (all the Claude Code prompts), a 404 (a stopped watch at 4:04).

Genericness check: a generic model would make a dark SaaS page with feature cards and a phone mockup. Changed: the
dial and the scroll-through-a-day carry the page; features are paired with real screens, not cards; security is
the engraved caseback, not a checklist grid; no gradients, no glass.

## Reduced motion and no JS

Everything visible, the day dial shown at 14:10 with its full trace drawn and the readout for that moment; the
hero clock shows the time at load without ticking.

## QA (2026-12-08, production build, one headless browser at a time)

- Outside critic, three fresh passes: 6.8, 7.2, 7.55 (Design 7.5, Usability 7.5, Creativity 7.5, Content 8;
  Semantics 8, Accessibility 8, WPO 9, Markup 8, Animations 7, Responsive 7).
- All pages: 0 axe violations, 0 console errors, skip link first, every focus stop visible, no overflow, no small
  targets, CLS 0, throttled mobile LCP 1.3 to 2.3 s, 22 KB JS gzipped, audit 0 FAIL / 0 WARN.
- shoot.mjs reports home "Copy prompt" as not reacting to hover; a replay of its exact pointer sequence shows
  the peach fill and lift applied (`:hover` matched), so this is a capture quirk, not a dead button.
- Left for later: a sticky, bullet-driven phone for "What's unusual comes first", collapsible prompts on /setup.
