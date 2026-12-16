#!/usr/bin/env bash
set -euo pipefail
pkg=com.zeroagent.app.a07
adb -e install app/build/outputs/apk/debug/app-debug.apk
adb -e install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
info=$(adb -e shell dumpsys package "$pkg")
grep -F "Package [$pkg]" <<< "$info"
if grep -Eq 'android.permission.INTERNET|ChromeAssistService' <<< "$info"; then exit 1; fi
phase() {
    adb -e shell am instrument -w -e class "com.zeroagent.app.A07Test#$1" \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/$1.log"
    grep -F 'OK (1 test)' "$RUNNER_TEMP/$1.log"
}
phase inputAndRecreate
adb -e shell am force-stop "$pkg"
test -z "$(adb -e shell pidof "$pkg" || true)"
phase coldRead
