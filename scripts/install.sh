#!/bin/sh
# Pocketwatch installer for macOS and Linux. Runs as you; never uses sudo.
#
#   curl -LsSf https://github.com/rajivk16/pocketwatch/releases/latest/download/install.sh | sh
#
# 1. installs uv (Astral's Python tool manager) if it is missing: its official installer for a pinned version,
#    checked against a pinned SHA-256 (that installer checks the uv binary it downloads in turn);
# 2. downloads this release's Pocketwatch wheel and its dependency lock, and checks both SHA-256s;
# 3. installs Pocketwatch with uv (uv brings its own Python 3.12 if needed), every dependency at the exact
#    version in the lock and checked against the lock's hashes;
# 4. runs `pocketwatch setup`: login entry, firewall advice, starts the agent. Arguments go to setup.
#
# PW_NO_MODIFY_PATH=1 leaves your shell profile alone.
# Testing a local build: PW_INSTALL_FROM=<wheel> PW_LOCK_FROM=<requirements.txt>.
set -eu

PW_VERSION="${PW_VERSION:-__PW_VERSION__}"
PW_WHEEL_SHA256="__PW_WHEEL_SHA256__"
PW_LOCK_SHA256="__PW_LOCK_SHA256__"
UV_VERSION="0.13.6"
UV_INSTALLER_SHA256="f7a56e7afaec49a3bcbc3ac3cdbe917e7c6ce30e0d815308a12e531aa5ef23b7"
REPO="https://github.com/rajivk16/pocketwatch"

say() { printf '%s\n' "$*"; }
fail() { printf 'pocketwatch install: %s\n' "$*" >&2; exit 1; }

fetch() {  # fetch URL FILE
  if command -v curl >/dev/null 2>&1; then curl -fsSL --proto '=https' --tlsv1.2 "$1" -o "$2"
  elif command -v wget >/dev/null 2>&1; then wget -q --https-only -O "$2" "$1"
  else fail "needs curl or wget"; fi
}

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

check() {  # check FILE EXPECTED WHAT
  got="$(sha256_of "$1")"
  [ "$got" = "$2" ] || fail "$3 checksum mismatch (expected $2, got $got); not installing"
}

PATH="$HOME/.local/bin:$PATH"
if ! command -v uv >/dev/null 2>&1; then
  say "Installing uv $UV_VERSION (the Python tool manager Pocketwatch runs on)..."
  tmp_uv="$(mktemp)"
  fetch "https://astral.sh/uv/${UV_VERSION}/install.sh" "$tmp_uv"
  got="$(sha256_of "$tmp_uv")"
  [ "$got" = "$UV_INSTALLER_SHA256" ] || { rm -f "$tmp_uv"; fail "uv installer checksum mismatch; not running it"; }
  if [ "${PW_NO_MODIFY_PATH:-}" = "1" ]; then UV_NO_MODIFY_PATH=1 sh "$tmp_uv"; else sh "$tmp_uv"; fi
  rm -f "$tmp_uv"
  command -v uv >/dev/null 2>&1 || fail "uv did not install; see https://docs.astral.sh/uv/"
fi

if [ -n "${PW_INSTALL_FROM:-}" ]; then
  wheel="$PW_INSTALL_FROM"
  lock="${PW_LOCK_FROM:?set PW_LOCK_FROM to the requirements.txt that goes with the wheel}"
else
  case "$PW_VERSION$PW_WHEEL_SHA256$PW_LOCK_SHA256" in
    *__PW_*) fail "this copy of the installer is not from a release; use the link on $REPO/releases" ;;
  esac
  dir="$(mktemp -d)"
  number="${PW_VERSION#v}"
  wheel="$dir/pocketwatch-$number-py3-none-any.whl"
  lock="$dir/pocketwatch-$number-requirements.txt"
  say "Downloading Pocketwatch $PW_VERSION..."
  fetch "$REPO/releases/download/$PW_VERSION/pocketwatch-$number-py3-none-any.whl" "$wheel"
  fetch "$REPO/releases/download/$PW_VERSION/pocketwatch-$number-requirements.txt" "$lock"
  check "$wheel" "$PW_WHEEL_SHA256" "wheel"
  check "$lock" "$PW_LOCK_SHA256" "dependency lock"
fi

# Exact versions from the lock; the tool install does not check hashes, so the second step re-installs every
# dependency into the tool's own environment with --require-hashes. A mismatch removes everything.
uv tool install --force --python 3.12 -c "$lock" "$wheel"
venv_python="$(uv tool dir)/pocketwatch/bin/python"
if ! uv pip install --quiet --require-hashes --reinstall -p "$venv_python" -r "$lock"; then
  uv tool uninstall pocketwatch >/dev/null 2>&1 || true
  fail "a dependency did not match the checksum in the lock; nothing was installed"
fi
[ "${PW_NO_MODIFY_PATH:-}" = "1" ] || uv tool update-shell >/dev/null 2>&1 || true
PATH="$(uv tool dir --bin):$PATH"

say ""
pocketwatch setup "$@"
