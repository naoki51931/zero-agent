#!/usr/bin/env bash
set -euo pipefail
mkdir -p emulator-evidence
trap 'adb logcat -d > emulator-evidence/logcat.txt || true; adb exec-out screencap -p > emulator-evidence/final.png || true' EXIT
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n com.zeroagent.app/.MainActivity | tee emulator-evidence/start.txt
grep -q 'Status: ok' emulator-evidence/start.txt
adb shell settings put secure enabled_accessibility_services com.zeroagent.app/.ChromeAssistService
adb shell settings put secure accessibility_enabled 1
sleep 8
adb shell dumpsys accessibility > emulator-evidence/accessibility.txt
grep -q 'ChromeAssistService' emulator-evidence/accessibility.txt
adb shell pidof com.zeroagent.app
adb shell uiautomator dump /sdcard/zero-agent-ui.xml
adb pull /sdcard/zero-agent-ui.xml emulator-evidence/ui.xml
echo 'Startup smoke test only; X and SeaArt end-to-end tests are not covered.'
