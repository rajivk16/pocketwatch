# Contributing

Thanks for helping. Small, focused pull requests are easiest to review; for anything larger, open an issue first
so we can agree on the shape.

## The two halves

**`agent/`**, the laptop side, is Python (3.10 to 3.13) managed with [uv](https://docs.astral.sh/uv/):

```sh
cd agent
uv sync
cd tests && uv run python -m unittest discover -s .
```

To try a change against a real phone or the emulator without touching your own install, run a throwaway agent
with its own state and port:

```sh
PW_HOME=/tmp/pw-test uv run pocketwatch start --port 8771
```

**`android/`**, the phone app, is Kotlin with Jetpack Compose and Material 3 Expressive. You need JDK 17 and the
Android SDK (compile SDK 37). The gate every change must pass, with warnings treated as errors:

```sh
cd android
./gradlew lintRelease testDebugUnitTest assembleDebug
```

`scripts/dev/emu.sh` boots an emulator, installs a build and takes screenshots (`PW_AVD` names your AVD).

## How the code is shaped

- Decisions live in plain, tested code: `agent/src/pocketwatch` on the laptop, `ui/state` and `core` in the app.
  Screens and platform glue only render or wire them. A change in behaviour comes with a test that fails without
  it.
- The protocol between the two is in [docs/PROTOCOL.md](docs/PROTOCOL.md). Changes are additive: an older app
  must keep working with a newer agent and the other way round.
- The app's design rules are in [docs/DESIGN.md](docs/DESIGN.md) (type, colour, motion, haptics), and its
  structure in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
- Everything from the network is untrusted: bounded, validated, never passed to a shell.

## Before you open a pull request

- The agent tests and the Android gate pass (CI runs both, on Windows, macOS and Linux for the agent).
- New behaviour has a test; UI changes come with a screenshot.
- No new dependency without a reason in the description. The app has no third-party runtime libraries beyond
  AndroidX and Compose, and the agent's list is short on purpose.
- Nothing personal in tests or fixtures (names, addresses, network names): use made-up values.

Security problems go through [SECURITY.md](SECURITY.md), not public issues.

By contributing you agree that your work is released under the [MIT licence](LICENSE).
