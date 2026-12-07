#!/usr/bin/env bash
# Builds everything a Pocketwatch release ships, into dist/:
#   pocketwatch-<v>-py3-none-any.whl     the agent
#   pocketwatch-<v>-requirements.txt     its dependency lock, every package pinned with hashes
#   install.sh, install.ps1              the installers, with the version and both SHA-256s baked in
#   setup-hwinfo.ps1                     the optional Windows sensor helper
#   pocketwatch.apk                      the signed Android app
#   SHA256SUMS                           checksums of all of the above
# and prints the APK signing certificate's SHA-256 for the release notes.
#
# Needs: uv, JDK 17 (JAVA_HOME), the Android SDK (ANDROID_HOME or android/local.properties) and the release key
# described by signing/keystore.properties (never committed). Runs on Linux, macOS and Git Bash on Windows.
#   scripts/release.sh            build
#   scripts/release.sh --check    also run the agent tests and the Android gate first
# PW_GRADLE_ARGS adds Gradle arguments (for example a smaller heap on a laptop short of memory).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIST="$ROOT/dist"
cd "$ROOT"

say() { printf '\n== %s\n' "$*"; }
fail() { printf 'release: %s\n' "$*" >&2; exit 1; }
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

# ---------------------------------------------------------------- one version everywhere
V="$(sed -n 's/^__version__ = "\(.*\)"/\1/p' agent/src/pocketwatch/__init__.py)"
APP_V="$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' android/app/build.gradle.kts)"
[ -n "$V" ] || fail "no __version__ in agent/src/pocketwatch/__init__.py"
[ "$V" = "$APP_V" ] || fail "agent is $V but the app is $APP_V: make them match"
[ -f signing/keystore.properties ] || fail "signing/keystore.properties is missing: the APK must be signed"
[ -z "$(git status --porcelain)" ] || fail "the working tree has changes: commit them so the release matches a commit"
say "Pocketwatch $V from $(git rev-parse --short HEAD)"

if [ "${1:-}" = "--check" ]; then
  say "Agent tests"
  (cd agent && uv sync --frozen --quiet && cd tests && uv run --frozen python -m unittest discover -s .)
  say "Android gate"
  (cd android && ./gradlew --no-daemon --console=plain ${PW_GRADLE_ARGS:-} lintRelease testDebugUnitTest)
fi

rm -rf "$DIST" && mkdir -p "$DIST"

# ---------------------------------------------------------------- agent
say "Agent wheel and lock"
(cd agent && uv build --wheel --out-dir "$DIST" --quiet)
WHEEL="pocketwatch-$V-py3-none-any.whl"
LOCK="pocketwatch-$V-requirements.txt"
[ -f "$DIST/$WHEEL" ] || fail "uv build did not produce $WHEEL"
(cd agent && uv export --frozen --no-dev --no-emit-project --no-header --format requirements-txt --quiet -o "$DIST/$LOCK")
grep -q -- "--hash=sha256:" "$DIST/$LOCK" || fail "the lock has no hashes"

# ---------------------------------------------------------------- installers
say "Installers"
WHEEL_SHA="$(sha "$DIST/$WHEEL")"
LOCK_SHA="$(sha "$DIST/$LOCK")"
for f in install.sh install.ps1; do
  sed -e "s/__PW_VERSION__/v$V/" -e "s/__PW_WHEEL_SHA256__/$WHEEL_SHA/" -e "s/__PW_LOCK_SHA256__/$LOCK_SHA/" \
    "scripts/$f" > "$DIST/$f"
  ! grep -qE "__PW_(VERSION|WHEEL_SHA256|LOCK_SHA256)__" "$DIST/$f" || fail "$f still has a placeholder"
done
cp scripts/setup-hwinfo.ps1 "$DIST/"

# ---------------------------------------------------------------- app
say "Android app (signed release)"
(cd android && ./gradlew --no-daemon --console=plain --quiet ${PW_GRADLE_ARGS:-} assembleRelease)
APK="android/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || fail "no signed APK at $APK (is the release key set up?)"
cp "$APK" "$DIST/pocketwatch.apk"

# The first SDK that really has build tools: Gradle's local.properties, then the environment (often stale).
LOCAL_SDK=""
[ -f android/local.properties ] && LOCAL_SDK="$(sed -n 's/^sdk\.dir=//p' android/local.properties | sed 's/\\:/:/g; s/\\\\/\//g')"
APKSIGNER=""
for SDK in "$LOCAL_SDK" "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
  [ -n "$SDK" ] || continue
  APKSIGNER="$(ls "$SDK"/build-tools/*/apksigner* 2>/dev/null | sort -V | tail -1 || true)"
  [ -n "$APKSIGNER" ] && break
done
[ -n "$APKSIGNER" ] || fail "apksigner not found in the Android SDK's build-tools"
CERT="$("$APKSIGNER" verify --print-certs "$DIST/pocketwatch.apk" | sed -n 's/.*certificate SHA-256 digest: //p' | head -1)"
[ -n "$CERT" ] || fail "apksigner could not verify the APK"

# ---------------------------------------------------------------- checksums
say "Checksums"
(cd "$DIST" && for f in "$WHEEL" "$LOCK" install.sh install.ps1 setup-hwinfo.ps1 pocketwatch.apk; do
  printf '%s  %s\n' "$(sha "$f")" "$f"
done > SHA256SUMS)
cat "$DIST/SHA256SUMS"

# The site shows these checksums and the APK's signing certificate, so they are committed with the release.
uv run --no-project --quiet python - "$DIST/SHA256SUMS" "$V" "$CERT" > "$ROOT/site/src/data/release.json" <<'EOF' || fail "could not write site/src/data/release.json"
import json, sys
sums = [dict(zip(("sha256", "file"), line.split(None, 1))) for line in open(sys.argv[1]) if line.strip()]
for s in sums: s["file"] = s["file"].strip()
print(json.dumps({"version": sys.argv[2], "apkCert": sys.argv[3], "sums": sums}, indent=2))
EOF

say "Done: dist/ holds Pocketwatch $V"
printf 'APK signing certificate SHA-256: %s\n' "$CERT"
printf 'Publish with: gh release create v%s dist/* --title "Pocketwatch %s" --notes-file <notes>\n' "$V" "$V"
