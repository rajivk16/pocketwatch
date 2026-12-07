# Pocketwatch

Your laptop, on your phone. See how hot and busy it is, whether Claude Code is still working, and what needs a
look, from across the room or across town. Free and open source.

**[getpocketwatch.vercel.app](https://getpocketwatch.vercel.app)** · [Download v1.0.0](https://github.com/rajivk16/pocketwatch/releases/latest)

- **What's unusual comes first.** Running hot, memory nearly full, battery low: those lead; everything else waits
  in a calm grid below.
- **Claude Code at a glance.** Which sessions are working, a "Claude · working 12 min" line in your notifications,
  and an alert when one finishes.
- **24 hours of history.** Tap any reading and drag across its chart; you feel each minute tick under your finger.
- **Eight home-screen widgets**, **alerts** for heat, battery and finished sessions, and a few **actions**
  (free up memory, close stale helpers) you can start from the phone.

Works with Windows, macOS and Linux laptops and Android phones (8.0 and up). Your readings stay on your own
network: no account, no cloud, no tracking. (The two optional Claude actions run your own Claude Code, which
sends it a short list of your largest processes.)

## Set it up with Claude Code (easiest)

Open Claude Code on your laptop and paste this:

```text
Set up Pocketwatch (https://github.com/rajivk16/pocketwatch) on this laptop. Read its README and
docs/SETUP-WITH-CLAUDE.md first. Install it with the official one-line installer for my operating system from
the latest release (never from the main branch), then run `pocketwatch doctor` and fix what it reports, asking
me before anything that needs administrator rights. When it is running, tell me how to install the phone app
and pair my phone, step by step.
```

More prompts (fixing a phone that can't find the laptop, temperatures, uninstalling) are in
[docs/SETUP-WITH-CLAUDE.md](docs/SETUP-WITH-CLAUDE.md).

## Set it up yourself

**1. On the laptop**, run one line in a terminal.

macOS or Linux:

```sh
curl -LsSf https://github.com/rajivk16/pocketwatch/releases/latest/download/install.sh | sh
```

Windows (PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -c "irm https://github.com/rajivk16/pocketwatch/releases/latest/download/install.ps1 | iex"
```

It installs the agent as you (no admin rights, except one Windows firewall prompt), sets it to start when you
sign in, and starts it. Every download is checked against a checksum before it runs.

**2. On the phone**, install the app from the
[latest release](https://github.com/rajivk16/pocketwatch/releases/latest) (`pocketwatch.apk`; Android asks you
to allow installs from your browser once).

**3. Pair.** On the same Wi-Fi, open the app and tap your laptop. Both screens show the same four-digit code;
press **Yes** on the laptop if they match. That's it.

If the phone can't find the laptop, run `pocketwatch doctor` on the laptop: it says what to fix.

## How it works

A small agent on the laptop reads the system (and HWiNFO on Windows, for temperatures) and answers the phone
over HTTPS on your home network. The phone pins the laptop's certificate when you pair, and each phone gets its
own key that you can revoke. Away from home it works through [Tailscale](https://tailscale.com) if you use it.
Details: [SECURITY.md](SECURITY.md), [docs/PROTOCOL.md](docs/PROTOCOL.md), [docs/SENSORS.md](docs/SENSORS.md).

## Uninstall

```sh
pocketwatch uninstall --purge
uv tool uninstall pocketwatch
```

Then remove the app from the phone.

## Contributing

Issues and pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Found a security problem? Please
report it privately: [SECURITY.md](SECURITY.md).

MIT licence.
