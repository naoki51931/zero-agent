#!/usr/bin/env bash
set -euo pipefail
pkg=com.zeroagent.app.hometest
test "$(adb -e shell getprop ro.kernel.qemu)" = 1
test "$(adb -e shell getprop ro.build.version.sdk)" = 35
adb -e install app/build/outputs/apk/debug/app-debug.apk
adb -e install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
info=$(adb -e shell dumpsys package "$pkg")
grep -F "Package [$pkg]" <<< "$info"
if grep -Eq 'android.permission.INTERNET|ChromeAssistService' <<< "$info"; then exit 1; fi
adb -e shell cmd connectivity airplane-mode enable
adb -e shell svc wifi disable
adb -e shell svc data disable
test "$(adb -e shell settings get global airplane_mode_on)" = 1
adb -e shell wm density 320
failed=0
for pair in "320 2.0" "216 2.0" "176 1.0" "412 1.0"; do
    read -r width scale <<< "$pair"
    adb -e shell wm size "$((width*2))x1280"
    adb -e shell settings put system font_scale "$scale"
    sleep 3
    adb -e logcat -c
    adb -e shell am instrument -w -e class com.zeroagent.app.HomeModeTest -e width "$width" -e scale "$scale" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/$width.log"
    adb -e logcat -d -s U08:I
    grep -F 'OK (1 test)' "$RUNNER_TEMP/$width.log" || failed=1
done
exit "$failed"
