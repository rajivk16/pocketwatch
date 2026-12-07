// Everything the site says, in one place.

export const site = {
  name: 'Pocketwatch',
  url: 'https://getpocketwatch.vercel.app',
  repo: 'https://github.com/rajivk16/pocketwatch',
  release: 'https://github.com/rajivk16/pocketwatch/releases/latest',
  title: 'Pocketwatch: your laptop, in your pocket',
  description:
    'Free, open-source Android app for your laptop: how hot and busy it is, whether Claude Code is still working, and what needs a look. Windows, macOS, Linux.',
};

/** Joins hard-wrapped lines inside a paragraph, so the browser does the wrapping. */
/** A line continues the one above unless it is blank, follows a blank, or starts a list item. */
export const unwrap = (t: string) =>
  t
    .split('\n')
    .reduce<string[]>((out, line) => {
      const prev = out[out.length - 1];
      const startsItem = /^\s*([-*]|\d+\.)\s/.test(line);
      if (prev !== undefined && prev.trim() !== '' && line.trim() !== '' && !startsItem) {
        out[out.length - 1] = `${prev.trimEnd()} ${line.trim()}`;
      } else {
        out.push(line);
      }
      return out;
    }, [])
    .join('\n');

export const download = {
  apk: `${site.release}/download/pocketwatch.apk`,
  sums: `${site.release}/download/SHA256SUMS`,
  sh: `curl -LsSf ${site.release}/download/install.sh | sh`,
  ps1: `powershell -ExecutionPolicy Bypass -c "irm ${site.release}/download/install.ps1 | iex"`,
};

export const claudePrompt = unwrap(`Set up Pocketwatch (https://github.com/rajivk16/pocketwatch) on this laptop. Read its README and
docs/SETUP-WITH-CLAUDE.md first. Install it with the official one-line installer for my operating system from
the latest release (never from the main branch), then run \`pocketwatch doctor\` and fix what it reports, asking
me before anything that needs administrator rights. When it is running, tell me how to install the phone app
and pair my phone, step by step.`);

// ---------------------------------------------------------------- a sample day (illustrative, not measured)
export interface Moment {
  minute: number; // minutes since midnight
  cpu: number; // percent
  temp: number; // °C
}

export interface DayEvent {
  minute: number;
  title: string;
  detail: string;
  tone: 'hot' | 'claude' | 'battery' | 'calm';
}

export const dayEvents: DayEvent[] = [
  { minute: 2 * 60 + 10, title: 'Asleep', detail: 'Lid closed. The app says when it last heard from the laptop.', tone: 'calm' },
  { minute: 9 * 60 + 5, title: 'Back online', detail: 'The phone finds the laptop again on home Wi-Fi.', tone: 'calm' },
  { minute: 11 * 60 + 40, title: 'Running hot', detail: '93 °C during a build. Busiest: node.', tone: 'hot' },
  { minute: 14 * 60 + 10, title: 'Claude finished', detail: 'api-server worked for 38 minutes, then went quiet.', tone: 'claude' },
  { minute: 18 * 60 + 30, title: 'Battery low', detail: '14 % and unplugged. One alert, then quiet until it charges.', tone: 'battery' },
  { minute: 22 * 60 + 20, title: 'Quiet', detail: 'Nothing needs a look.', tone: 'calm' },
];

/** 96 quarter-hours of a believable laptop day (deterministic, so every build draws the same trace). */
export function sampleDay(): Moment[] {
  let seed = 7;
  const rand = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
  const out: Moment[] = [];
  for (let i = 0; i < 96; i++) {
    const h = i / 4;
    let cpu: number;
    if (h < 8.75) cpu = 3 + rand() * 4; // asleep
    else if (h < 11.25) cpu = 22 + rand() * 18; // morning work
    else if (h < 12.25) cpu = 78 + rand() * 18; // the build
    else if (h < 13.25) cpu = 8 + rand() * 8; // lunch
    else if (h < 14.25) cpu = 40 + rand() * 22; // Claude working
    else if (h < 16) cpu = 25 + rand() * 15;
    else if (h < 17) cpu = 50 + rand() * 12; // a video call
    else if (h < 21.5) cpu = 15 + rand() * 15;
    else cpu = 4 + rand() * 6;
    const temp = 40 + cpu * 0.55 + rand() * 2;
    out.push({ minute: i * 15, cpu: Math.round(cpu), temp: Math.round(temp) });
  }
  return out;
}
