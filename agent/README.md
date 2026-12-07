# Pocketwatch agent

The small program that runs on your laptop and answers the Pocketwatch phone app: system readings, Claude Code
sessions, 24 hours of history, and a fixed list of actions. HTTPS on your home network (port 8765) with a
certificate the phone pins, one key per paired phone, nothing sent anywhere else.

Install it with the one-line installer from the [project README](https://github.com/rajivk16/pocketwatch); this
page is for working on the agent itself.

## Commands

| Command | What it does |
| --- | --- |
| `pocketwatch setup` | Sets the laptop up: starts at login, opens the firewall for private networks, starts the agent. Safe to run again. |
| `pocketwatch doctor` | What works on this laptop and what to fix (`--json` for scripts). |
| `pocketwatch pair` | Shows the pairing QR code (address and certificate only; you approve the phone on the laptop). |
| `pocketwatch approve` | Answers a waiting pairing request from the terminal (when no dialog can be shown). |
| `pocketwatch devices` / `revoke <id>` | Lists paired phones / removes one. |
| `pocketwatch rotate` | New certificate and an empty device list: every phone pairs again. |
| `pocketwatch status` | Is the agent running. |
| `pocketwatch start` | Serves the phone (what the login entry runs). |
| `pocketwatch uninstall` | Stops the agent and removes what setup added (`--purge` also deletes pairings and the certificate). |

## Where things live

State is in `~/.pocketwatch` (`PW_HOME` overrides it): the certificate and key, hashed device keys, the actions
list (`actions.json`), the history and a log. The folder is readable by you only.

| Variable | For |
| --- | --- |
| `PW_HOME` | another state folder |
| `PW_APPROVE` | `auto` or `deny` instead of asking (tests and unattended runs only) |
| `PW_ACTIONS` | another actions file (tests) |
| `PW_CLAUDE_CMD` | a JSON command standing in for `claude` (tests) |

## Actions

`actions.json` lists what the phone may start; the phone sends an action's id, never a command. The defaults:
*Clean stale helpers* (orphaned headless browsers and idle dev-server or MCP helpers, closed by the agent's own
rules), and two Claude Code reports (*Free up RAM*, *Deep clean*) where the agent cleans first, then hands Claude
a snapshot to read with no tools at all. You can add your own `claude` actions with `allowed_tools`; whatever you
allow there runs unattended, so allow as little as the task needs. See [SECURITY.md](../SECURITY.md).

## Develop

```sh
cd agent
uv sync
cd tests && uv run python -m unittest discover -s .
```

Python 3.10 to 3.13 on Windows, macOS and Linux (CI runs all six). The wire protocol is in
[docs/PROTOCOL.md](../docs/PROTOCOL.md); per-system sensors in [docs/SENSORS.md](../docs/SENSORS.md).
