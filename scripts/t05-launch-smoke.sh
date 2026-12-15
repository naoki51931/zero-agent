#!/usr/bin/env bash
set -euo pipefail

app=com.zeroagent.app
component="$app/.MainActivity"
evidence=emulator-evidence
mkdir -p "$evidence"
step() { printf '\n==> %s\n' "$*"; }
fail() { printf 'Smoke test failed: %s\n' "$*" >&2; exit 1; }
collect_evidence() {
  adb logcat -d > "$evidence/logcat.txt" || true
  adb exec-out screencap -p > "$evidence/final.png" || true
}
trap collect_evidence EXIT

adb shell getprop ro.build.version.sdk | tr -d '\r' | tee "$evidence/api.txt"
grep -Fxq 29 "$evidence/api.txt" || fail 'expected API 29'

step 'Install and start the debug APK'
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n "$component" | tee "$evidence/start.txt"
grep -q 'Status: ok' "$evidence/start.txt" || fail 'MainActivity did not launch'

# T05 stops after the same launch and package checks as emulator-smoke.sh.
step 'Capture and verify the Zero Agent activity UI'
ui_path=/data/local/tmp/zero-agent-ui.xml
for attempt in {1..3}; do
  adb shell rm -f "$ui_path"
  if adb shell uiautomator dump "$ui_path" && adb pull "$ui_path" "$evidence/ui.xml" &&
     grep -Fq "package=\"$app\"" "$evidence/ui.xml"; then
    break
  fi
  rm -f "$evidence/ui.xml"
  sleep 2
done
test -s "$evidence/ui.xml" || fail 'could not capture an app-owned UI hierarchy'

echo 'API 29 launch and app-owned UI verified. Service initialization is outside this check.'
