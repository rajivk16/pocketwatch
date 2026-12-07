#!/usr/bin/env bash
# Emulator helper for visual QA (Git Bash on Windows). One emulator, headless, GPU-accelerated if possible.
# Memory: PW_EMU_MEM megabytes (default 2048). AVD: PW_AVD (default pw35), found in ANDROID_AVD_HOME if set.
#   scripts/dev/emu.sh start [gpu]     boot the AVD (gpu: host | angle_indirect | swiftshader_indirect, default host)
#   scripts/dev/emu.sh wait            block until the system is fully booted
#   scripts/dev/emu.sh install <apk>   install (replace) an APK
#   scripts/dev/emu.sh launch          open the app
#   scripts/dev/emu.sh shot <name>     screenshot to shots/<name>.png
#   scripts/dev/emu.sh tap <x> <y>     tap in screen pixels
#   scripts/dev/emu.sh swipe <x1> <y1> <x2> <y2> [ms]
#   scripts/dev/emu.sh key <KEYCODE>   e.g. KEYCODE_HOME, KEYCODE_BACK
#   scripts/dev/emu.sh text <string>   type text
#   scripts/dev/emu.sh ui              dump visible UI text and bounds (uiautomator)
#   scripts/dev/emu.sh stop            shut the emulator down
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# The first of these that holds platform-tools (a stale ANDROID_SDK_ROOT is common).
SDK=""
for d in "${PW_SDK:-}" "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/Library/Android/sdk"; do
  if [ -n "$d" ] && [ -d "$d/platform-tools" ]; then SDK="$d"; break; fi
done
[ -n "$SDK" ] || { echo "no Android SDK found: set PW_SDK" >&2; exit 1; }
EXE=""; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) EXE=".exe" ;; esac
ADB="$SDK/platform-tools/adb$EXE"
AVD="${PW_AVD:-pw35}"
export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"
export MSYS_NO_PATHCONV=1
SHOTS="$ROOT/shots"
mkdir -p "$SHOTS"

cmd="${1:-}"; shift || true
case "$cmd" in
  start)
    gpu="${1:-host}"
    ( "$SDK/emulator/emulator$EXE" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot -gpu "$gpu" -memory "${PW_EMU_MEM:-2048}" -cores 2 > "$SHOTS/emu.log" 2>&1 & )
    echo "emulator starting with gpu=$gpu (scripts/dev/emu.sh wait)" ;;
  wait)
    "$ADB" wait-for-device
    for i in $(seq 1 90); do
      b=$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
      if [ "$b" = "1" ] && "$ADB" shell service check activity 2>/dev/null | grep -q "Service activity: found" && "$ADB" shell service check package 2>/dev/null | grep -q "found"; then break; fi
      sleep 5
    done
    for s in window_animation_scale transition_animation_scale animator_duration_scale; do "$ADB" shell settings put global $s 1 >/dev/null 2>&1; done
    "$ADB" shell input keyevent KEYCODE_WAKEUP; "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1
    sleep 5; echo "booted (waited ~$((i*5))s)" ;;
  install) "$ADB" install -r "$1" 2>&1 | tail -1 ;;
  launch)  "$ADB" shell monkey -p "${PW_PKG:-io.github.rajivk16.pocketwatch}" -c android.intent.category.LAUNCHER 1 2>&1 | tail -1 ;;
  shot)
    name="${1:-shot}"
    if "$ADB" exec-out screencap -p > "$SHOTS/$name.png" 2>/dev/null && [ "$(stat -c %s "$SHOTS/$name.png")" -gt 5000 ]; then
      echo "$SHOTS/$name.png"
    else
      # fall back to the emulator console's own screenshot
      rm -f "$SHOTS"/Screenshot_*.png
      "$ADB" emu screenrecord screenshot "$(cygpath -w "$SHOTS")" >/dev/null 2>&1
      for i in $(seq 1 20); do f=$(ls "$SHOTS"/Screenshot_*.png 2>/dev/null | head -1); [ -n "$f" ] && break; sleep 1; done
      [ -n "${f:-}" ] && mv "$f" "$SHOTS/$name.png" && echo "$SHOTS/$name.png" || echo "screenshot failed"
    fi ;;
  tap)   "$ADB" shell input tap "$1" "$2" ;;
  swipe) "$ADB" shell input swipe "$1" "$2" "$3" "$4" "${5:-300}" ;;
  key)   "$ADB" shell input keyevent "$1" ;;
  text)  "$ADB" shell input text "$1" ;;
  ui)
    "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    "$ADB" exec-out cat /sdcard/ui.xml | python -c "
import sys,re
x=sys.stdin.read()
for m in re.finditer(r'<node[^>]*?text=\"([^\"]*)\"[^>]*?content-desc=\"([^\"]*)\"[^>]*?bounds=\"(\[[^\]]*\]\[[^\]]*\])\"',x):
    t=m.group(1) or m.group(2)
    if t: print(m.group(3),t)
" ;;
  stop) "$ADB" emu kill >/dev/null 2>&1; sleep 3; taskkill //IM qemu-system-x86_64-headless.exe //F >/dev/null 2>&1; taskkill //IM emulator.exe //F >/dev/null 2>&1; echo stopped ;;
  *) sed -n '2,15p' "$0" ;;
esac
