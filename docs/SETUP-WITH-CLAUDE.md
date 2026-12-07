# Set up Pocketwatch with Claude Code

Copy a prompt, paste it into [Claude Code](https://claude.com/claude-code) running on your laptop, and let it do
the work. Each prompt says what it should and should not do; Claude asks before anything that needs
administrator rights.

## Install

```text
Set up Pocketwatch (https://github.com/rajivk16/pocketwatch) on this laptop.

1. Read the project's README.md, SECURITY.md and docs/SETUP-WITH-CLAUDE.md first.
2. Work out my operating system and install with the official one-line installer from the LATEST RELEASE
   (https://github.com/rajivk16/pocketwatch/releases/latest), never from the main branch or by cloning.
   The installer checks every download against a checksum; if it reports a mismatch, stop and tell me.
3. Run `pocketwatch doctor` and fix what it reports. Ask me before any step that needs administrator rights
   (on Windows, the firewall prompt; on Linux, ufw or firewalld).
4. Tell me, step by step, how to install the phone app (pocketwatch.apk from the same release) and pair:
   open the app on the same Wi-Fi, tap the laptop, check that both screens show the same code, press Yes.
5. Afterwards, run `pocketwatch devices` and confirm my phone is listed.
```

## My phone can't find the laptop

```text
My phone's Pocketwatch app can't find or reach this laptop. Diagnose it:

1. Run `pocketwatch status` and `pocketwatch doctor --json` and read every row.
2. Check that the agent is listening on port 8765, that this network is marked private (Windows: Settings >
   Network & internet > your network > Private), and that the firewall allows port 8765 on private networks.
3. Check that the phone and laptop are on the same Wi-Fi (not a guest network, which usually blocks
   devices from seeing each other).
4. If discovery is blocked but the laptop answers, tell me how to pair by address instead (`pocketwatch pair`
   shows a QR code with the address).
Explain what you found in plain words and fix what you can; ask before changing firewall or network settings.
```

## Show temperatures and fans

```text
Pocketwatch shows "Needs helper" for temperatures or fans on this laptop. Read docs/SENSORS.md in
https://github.com/rajivk16/pocketwatch and set up what my operating system needs:
- Windows: install HWiNFO64 (from hwinfo.com, sensors-only mode is enough), then guide me through running
  scripts/setup-hwinfo.ps1 from the latest release as administrator, and tell me which readings to set to
  "Report value in Gadget" in HWiNFO.
- Linux: install lm-sensors with my package manager and run `sudo sensors-detect` (ask me first).
- macOS: explain what macOS shares without administrator rights and what the options are.
Then run `pocketwatch doctor` and confirm the readings appear.
```

## Use it away from home

```text
I want Pocketwatch to work when my phone is away from home Wi-Fi. Read the "Away from home" part of
https://github.com/rajivk16/pocketwatch/blob/main/docs/PROTOCOL.md. Check whether Tailscale is installed and
signed in on this laptop; if not, explain how to install it on the laptop and the phone with the same account.
Then confirm the laptop's Tailscale address starts with 100. and that `pocketwatch doctor` is happy. The app
learns that address by itself the next time the phone is on home Wi-Fi.
```

## Add my own action

```text
Help me add an action to Pocketwatch's actions file (~/.pocketwatch/actions.json) that <describe what you want>.
Read the "Actions" part of agent/README.md and SECURITY.md in https://github.com/rajivk16/pocketwatch first.
Keep the existing actions. Give a `claude` action the fewest `allowed_tools` the job needs, with patterns
such as "Bash(git status:*)" rather than bare "Bash", and explain what each allowed tool lets it do unattended.
Validate the file is still valid JSON, then tell me to refresh the Actions tab in the app.
```

## Uninstall

```text
Remove Pocketwatch from this laptop completely: run `pocketwatch uninstall --purge` (it stops the agent,
removes the login entry and firewall rules, and deletes pairings and the certificate), then
`uv tool uninstall pocketwatch`. Show me what was removed. Don't uninstall uv itself unless I ask.
```
