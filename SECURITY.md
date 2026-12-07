# Security

Pocketwatch puts a small server on your laptop, so it was built to be boring to attack. This page says what it
protects, how, and what it does not try to do.

## Report a problem

Please report vulnerabilities privately through GitHub:
**[Report a vulnerability](https://github.com/rajivk16/pocketwatch/security/advisories/new)** (Security tab >
Report a vulnerability). Don't open a public issue for it. You'll get an answer within a week; fixes ship as a
new release with a note on what changed.

## What it protects against

**Someone else on your network** (a coffee-shop Wi-Fi, a guest on your home network) can see that a Pocketwatch
laptop exists and its name, but cannot read anything from it or start anything on it.

- The agent answers private-network addresses only (home networks and Tailscale); anything else is dropped
  before the encryption handshake.
- Everything is HTTPS. The phone pins the laptop's exact certificate when you pair; a different certificate is
  refused, so a machine in the middle can't impersonate your laptop.
- Pairing needs you at the laptop: the phone and the laptop each show a four-digit code computed from both sides'
  random values and the certificate (commit-then-reveal, so neither side can steer it), and you press Yes on
  the laptop. The QR code holds no secret, just where the laptop is and which certificate it uses.
- Each phone gets its own random key. The laptop stores only a salted hash of it. You can list phones and revoke
  any one (`pocketwatch devices`, `pocketwatch revoke <id>`, or from the app).
- Limits on everything unauthenticated: a few pairing requests per address, four approval dialogs per ten
  minutes for the whole laptop, a lockout after five wrong keys, at most 32 connections at once (4 per address),
  10 seconds per request, 1 KB request bodies and small headers.

**A lost or stolen phone** that is still paired can read the same readings you see and start the actions in
your list. It can't run anything else: the phone sends an action's name, never a command. Revoke it from the
laptop with `pocketwatch revoke <id>`.

**Tampered downloads.** The installers check the Pocketwatch package, its dependency lock and uv against
checksums baked into each release before running anything, and install every dependency at an exact version
with its hash checked. They never use sudo; on Windows the only administrator step is the firewall prompt, and
the command that prompt runs carries its script inline (nothing is read from your folders after you press Yes).

**Leaks.** Process command lines and run output can hold other programs' secrets, so values of options like
`--api-key` or `token=` and long random-looking strings are redacted before anything leaves the laptop.

## The Claude actions

*Free up RAM* and *Deep clean* use Claude Code on your laptop, signed in to your own account. Pocketwatch closes
only what its own tested rules allow (orphaned headless browsers, idle dev-server and MCP helpers), then gives
Claude a text snapshot (memory, and your 25 largest processes with command lines redacted) and **no tools**:
Claude writes a short report and suggestions and cannot run anything. That snapshot is sent to Anthropic as part
of the request, like anything else you ask Claude Code.

If you add your own `claude` actions to `~/.pocketwatch/actions.json`, the tools you list in `allowed_tools`
run unattended when the action starts. Allow as little as the job needs, with patterns such as
`Bash(git status:*)` rather than a bare `Bash`.

## What it does not try to do

- **Protect you from software already running as you on the laptop.** Such a program can read your files,
  including Pocketwatch's state folder, and change Pocketwatch itself. That's the operating system's job.
- **Hide that a Pocketwatch laptop exists** on your local network: its name, the number of paired phones and its
  Tailscale address (if any) are visible to devices there, so that phones can find it.
- **Work as a remote-access tool.** It reads, and starts a short fixed list of actions. There is no shell, file
  access or screen sharing, by design.

## Where things are

Everything Pocketwatch keeps is in `~/.pocketwatch`, readable by you only: the certificate and its private key,
hashed phone keys, the actions list, 24 hours of readings and a log. `pocketwatch uninstall --purge` deletes it.
