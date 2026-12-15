#!/usr/bin/env bash
set -euo pipefail

app=com.zeroagent.app
service="$app/$app.ChromeAssistService"
component="$app/.MainActivity"
evidence=emulator-evidence
mkdir -p "$evidence"
step() { printf '\n==> %s\n' "$*"; }
fail() { printf 'Smoke test failed: %s\n' "$*" >&2; exit 1; }
collect_evidence() {
  adb logcat -d > "$evidence/logcat.txt" || true
  adb shell dumpsys accessibility > "$evidence/accessibility.txt" || true
  if [[ "${GITHUB_HEAD_REF:-}" != "codex/a08-local-frame-rotation" ]]; then
    adb exec-out screencap -p > "$evidence/final.png" || true
  fi
}
trap collect_evidence EXIT

step 'Install and start the debug APK'
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n "$component" | tee "$evidence/start.txt"
grep -q 'Status: ok' "$evidence/start.txt" || fail 'MainActivity did not launch'

# Dump before enabling the service: UI Automator may temporarily suppress accessibility services.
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

step 'Enable the accessibility service and wait for its initialization'
adb shell settings put secure enabled_accessibility_services "$service"
adb shell settings put secure accessibility_enabled 1
adb shell settings get secure enabled_accessibility_services | tr -d '\r' | tee "$evidence/enabled-services.txt"
grep -Fxq "$service" "$evidence/enabled-services.txt" || fail 'service was not added to the emulator setting'

connected=false
for attempt in {1..20}; do
  pid="$(adb shell pidof -s "$app" | tr -d '\r' || true)"
  if [[ "$pid" =~ ^[0-9]+$ ]] &&
     adb logcat -d --pid="$pid" -s ZeroAgentSmoke:I > "$evidence/service-connect.txt" &&
     grep -Fq 'ChromeAssistService initialized' "$evidence/service-connect.txt"; then
    connected=true
    break
  fi
  sleep 2
done
"$connected" || fail 'ChromeAssistService initialization was not observed in the running app'

echo 'Startup smoke passed: MainActivity UI and accessibility service initialization verified. X and SeaArt end-to-end tests are not covered.'
