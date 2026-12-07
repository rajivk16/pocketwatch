// Pocketwatch site motion (Anime.js v4). Verb: tick and settle. Hands and numbers advance in steps and arrive
// with a short spring (an escapement's recoil); nothing glides for long. One engine clock drives everything.
import { animate, createTimeline, createTimer, onScroll, spring, stagger, utils } from 'animejs';

declare global {
  interface Window { __motionReady?: boolean; __timeline?: unknown }
}

const SETTLE = spring({ bounce: 0.3, duration: 420 });
const OUT = 'out(4)';
const reduce = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
const $ = <T extends Element = HTMLElement>(sel: string, root: ParentNode = document) => root.querySelector<T>(sel);
const $$ = <T extends Element = HTMLElement>(sel: string, root: ParentNode = document) => [...root.querySelectorAll<T>(sel)];

// ---------------------------------------------------------------- always (motion or not)
function copyButtons() {
  $$<HTMLButtonElement>('[data-copy]').forEach((btn) => {
    const text = btn.firstChild as Text;
    const label = text.data;
    btn.addEventListener('click', async () => {
      const source = document.getElementById(btn.dataset.copy!)?.textContent ?? '';
      try {
        await navigator.clipboard.writeText(source.trim());
        btn.dataset.copied = 'true';
        text.data = 'Copied';
        const say = $('[data-announce]');
        if (say) say.textContent = 'Copied to the clipboard';
      } catch {
        text.data = 'Select and copy';
      }
      createTimer({ duration: 1800, onComplete: () => { text.data = label; delete btn.dataset.copied; } });
    });
  });
}

function tabs() {
  const list = $('[data-tabs]');
  if (!list) return;
  const buttons = $$<HTMLButtonElement>('[role="tab"]', list);
  const select = (b: HTMLButtonElement, focus = false) => {
    buttons.forEach((x) => {
      const on = x === b;
      x.setAttribute('aria-selected', String(on));
      x.tabIndex = on ? 0 : -1;
      const panel = document.getElementById(x.getAttribute('aria-controls')!);
      if (panel) panel.hidden = !on;
    });
    if (focus) b.focus();
  };
  // Start on the visitor's own system.
  const windows = /Windows/i.test(navigator.userAgent);
  select(windows ? buttons[1] : buttons[0]);
  buttons.forEach((b, i) => {
    b.addEventListener('click', () => select(b));
    b.addEventListener('keydown', (e) => {
      if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
      e.preventDefault();
      select(buttons[(i + (e.key === 'ArrowRight' ? 1 : buttons.length - 1)) % buttons.length], true);
    });
  });
}

// ---------------------------------------------------------------- the header steps aside on the way down
function header() {
  const top = $('[data-top]');
  if (!top) return;
  let last = 0;
  onScroll({
    target: document.body,
    enter: 'top top',
    leave: 'bottom bottom',
    onUpdate: () => {
      const y = window.scrollY;
      top.dataset.scrolled = String(y > 24);
      top.dataset.hidden = String(y > 240 && y > last && !reduce());
      last = y;
    },
  });
}

// ---------------------------------------------------------------- the hero dial keeps your time
function minuteOfDay(d = new Date()) {
  return d.getHours() * 60 + d.getMinutes() + d.getSeconds() / 60;
}

function setClock(dial: SVGElement, animateIt: boolean) {
  const now = new Date();
  const hour = (minuteOfDay(now) / 1440) * 360;
  const minute = ((now.getMinutes() + now.getSeconds() / 60) / 60) * 360;
  const second = now.getSeconds() * 6;
  const hands = {
    hour: $('[data-hand="hour"]', dial),
    minute: $('[data-hand="minute"]', dial),
    second: $('[data-hand="second"]', dial),
  };
  if (!animateIt) {
    utils.set(hands.hour!, { rotate: hour });
    utils.set(hands.minute!, { rotate: minute });
    utils.set(hands.second!, { rotate: second });
    return { hour, minute, second };
  }
  return { hour, minute, second, hands };
}

function clock(dial: SVGElement, intro: boolean) {
  const secondHand = $('[data-hand="second"]', dial)!;
  const minuteHand = $('[data-hand="minute"]', dial)!;
  const hourHand = $('[data-hand="hour"]', dial)!;
  let shown = Math.round(new Date().getTime() / 1000);
  // The seconds hand ticks once a second and settles; it never sweeps. Angles keep growing so 59 -> 0 turns forward.
  let angle = new Date().getSeconds() * 6;
  const tick = () => {
    const nowS = Math.round(Date.now() / 1000);
    if (nowS === shown) return;
    angle += (nowS - shown) * 6;
    shown = nowS;
    animate(secondHand, { rotate: angle, ease: SETTLE });
    const t = setClock(dial, true);
    utils.set(minuteHand, { rotate: t.minute });
    utils.set(hourHand, { rotate: t.hour });
  };
  const timer = createTimer({ duration: 250, loop: true, onLoop: tick, autoplay: !intro });
  // Off screen, the watch stops (nothing hidden keeps the engine busy).
  new IntersectionObserver(([e]) => (e.isIntersecting ? timer.play() : timer.pause())).observe(dial);
  return { timer, start: () => { angle = new Date().getSeconds() * 6; shown = Math.round(Date.now() / 1000); timer.play(); } };
}

// ---------------------------------------------------------------- hero intro: the dial winds up
function intro(dial: SVGElement | null) {
  const tl = createTimeline({ defaults: { ease: OUT } });
  const lines = $$('[data-intro="line"]');
  const fades = $$('[data-intro="fade"]');
  const rises = $$('[data-intro="rise"]'); // stays visible from the first paint (it is often the LCP element)
  const phone = $$('[data-intro="phone"]');
  if (lines.length) tl.add(lines, { y: ['105%', '0%'], duration: 900, delay: stagger(90) }, 0);
  if (rises.length) tl.add(rises, { y: [12, 0], duration: 700 }, 200);
  if (fades.length) tl.add(fades, { opacity: [0, 1], y: [16, 0], duration: 700, delay: stagger(70) }, 300);
  if (dial) {
    const ticks = $$('.tick', dial);
    tl.add('[data-intro="dial"]', { opacity: [0, 1], duration: 400 }, 0)
      .add(ticks, { opacity: [0, 1], duration: 160, delay: stagger(6) }, 80); // a sweep once round the dial
    const t = setClock(dial, true);
    if ('hands' in t && t.hands) {
      tl.add(t.hands.hour!, { rotate: [0, t.hour], duration: 900, ease: spring({ bounce: 0.22, duration: 900 }) }, 360)
        .add(t.hands.minute!, { rotate: [0, t.minute], duration: 900, ease: spring({ bounce: 0.22, duration: 900 }) }, 420)
        .add(t.hands.second!, { rotate: [0, t.second], duration: 700, ease: SETTLE }, 480);
    }
  }
  if (phone.length) tl.add(phone, { opacity: [0, 1], y: [48, 0], duration: 1000 }, 420);
  if (new URLSearchParams(location.search).has('motion-debug')) window.__timeline = tl;
  return tl;
}

// ---------------------------------------------------------------- A day on the dial (signature)
interface DayData {
  moments: { minute: number; cpu: number; temp: number }[];
  events: { minute: number; title: string; detail: string; tone: string }[];
}

function day() {
  const section = $('[data-day]');
  const dataEl = $('[data-day-data]');
  if (!section || !dataEl) return;
  const data: DayData = JSON.parse(dataEl.textContent ?? '{}');
  const svg = $<SVGSVGElement>('svg[data-dial="day"]', section)!;
  const bars = $$<SVGLineElement>('[data-bar]', svg);
  const hand = $('[data-hand="day"]', svg)!;
  const marks = $$<SVGCircleElement>('[data-mark]', svg);
  const r = {
    time: $('[data-r-time]', section)!,
    cpu: $('[data-r-cpu]', section)!,
    temp: $('[data-r-temp]', section)!,
    tone: $('[data-r-tone]', section)!,
    title: $('[data-r-title]', section)!,
    detail: $('[data-r-detail]', section)!,
  };
  const hhmm = (m: number) => `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
  const near = (m: number) => data.events.find((e) => Math.abs(e.minute - m) <= 25);

  let shownIndex = -1;
  let prevLit = bars.length - 1; // the static frame lights everything up to 14:10; the first show() resets it
  let shownEvent: string | null = null;
  const show = (i: number) => {
    if (i === shownIndex) return;
    shownIndex = i;
    const m = data.moments[i];
    // Tick: the hand advances a quarter-hour at a time and settles.
    animate(hand, { rotate: (m.minute / 1440) * 360, ease: SETTLE });
    // Only the bars between the old and the new position change (scrubbing never rewrites all 96).
    const from = Math.min(prevLit, i), to = Math.max(prevLit, i);
    for (let j = Math.max(0, from); j <= to && j < bars.length; j++) bars[j].dataset.lit = String(j <= i);
    prevLit = i;
    r.time.textContent = hhmm(m.minute);
    r.cpu.textContent = String(m.cpu);
    r.temp.textContent = String(m.temp);
    const ev = near(m.minute);
    const key = ev ? ev.title : m.cpu > 70 ? 'busy' : 'calm';
    marks.forEach((mk) => (mk.dataset.active = String(Number(mk.dataset.mark) <= m.minute + 25)));
    if (key === shownEvent) return;
    shownEvent = key;
    r.tone.dataset.rTone = ev ? ev.tone : 'calm';
    r.title.textContent = ev ? ev.title : m.cpu > 70 ? 'Busy' : m.cpu < 10 ? 'Idle' : 'Working';
    r.detail.textContent = ev ? ev.detail : 'Nothing needs a look.';
    animate([r.title, r.detail], { opacity: [0, 1], y: [10, 0], duration: 380, ease: OUT, delay: stagger(50) });
  };

  const proxy = { t: 0 };
  animate(proxy, {
    t: [0, 1],
    ease: 'linear',
    duration: 1000,
    autoplay: onScroll({ target: section, enter: 'top top', leave: 'bottom bottom', sync: 0.2 }),
    onUpdate: () => show(Math.min(data.moments.length - 1, Math.floor(proxy.t * data.moments.length))),
  });
  show(0);
}

// ---------------------------------------------------------------- reveals, the caseback turns slowly
function reveals() {
  $$('[data-reveal-group]').forEach((group) => {
    animate($$('[data-reveal]', group), {
      opacity: [0, 1],
      y: [28, 0],
      duration: 700,
      ease: OUT,
      delay: stagger(70),
      autoplay: onScroll({ target: group, enter: 'bottom-=12% top', repeat: false }),
    });
  });
  const ring = $('[data-caseback-ring]');
  if (ring) {
    // The engraving turns like a bezel, one notch a second while the caseback is in view.
    let deg = 0;
    const turn = createTimer({ duration: 1000, loop: true, autoplay: false, onLoop: () => {
      deg -= 2;
      animate(ring, { rotate: deg, ease: SETTLE });
    } });
    new IntersectionObserver(([e]) => (e.isIntersecting ? turn.play() : turn.pause())).observe(ring);
  }
}

// Keyboard users never land on something still waiting to be revealed: focus shows it at once.
function focusReveals() {
  document.addEventListener('focusin', (e) => {
    const el = (e.target as Element | null)?.closest<HTMLElement>('[data-reveal]');
    if (el && getComputedStyle(el).opacity !== '1') utils.set(el, { opacity: 1, y: 0 });
  });
}

// In-page links glide (pointer only; keyboard focus and reduced motion jump at once).
function anchorGlide() {
  document.addEventListener('click', (e) => {
    const a = (e.target as Element | null)?.closest<HTMLAnchorElement>('a[href*="#"]');
    if (!a || reduce() || a.pathname !== location.pathname) return;
    const target = document.getElementById(decodeURIComponent(a.hash.slice(1)));
    if (!target) return;
    e.preventDefault();
    target.scrollIntoView({ behavior: 'smooth' });
    history.pushState(null, '', a.hash);
    target.focus({ preventScroll: true });
  });
}

// ---------------------------------------------------------------- boot
export function boot() {
  copyButtons();
  tabs();
  header();
  focusReveals();
  anchorGlide();
  const dial = $<SVGElement>('svg[data-dial="clock"]');
  if (reduce()) {
    if (dial) setClock(dial, false);
    window.__motionReady = true;
    return;
  }
  if (dial) {
    const c = clock(dial, true);
    intro(dial).then(() => c.start());
  } else if ($('[data-intro]')) {
    intro(null);
  }
  day();
  reveals();
  window.__motionReady = true;
}
