#!/usr/bin/env bash
# Visual QA for the themes (debug build on the emulator): for each THEME:APPEARANCE, store the look, cold-start
# the app on a tab and shoot it.   tools/theme-shots.sh [TAB] THEME:APPEARANCE ...   e.g. LIVE EMBER:DARK
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ADB="${ADB:-adb}"
PKG=io.github.rajivk16.pocketwatch
export MSYS_NO_PATHCONV=1
tab="${1:-LIVE}"; shift
for pair in "$@"; do
  theme="${pair%%:*}"; look="${pair##*:}"
  "$ADB" shell am force-stop $PKG
  printf '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n    <string name="theme">%s</string>\n    <string name="appearance">%s</string>\n    <string name="contrast">STANDARD</string>\n</map>\n' "$theme" "$look" \
    | "$ADB" shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/look.xml'"
  "$ADB" shell am start -n $PKG/io.github.rajivk16.pocketwatch.MainActivity --es tab "$tab" >/dev/null
  sleep 5
  "$ADB" exec-out screencap -p > "$ROOT/shots/th_$(echo "$tab-$theme-$look" | tr 'A-Z' 'a-z').png"
  echo "$tab $theme $look"
done
