#!/usr/bin/env bash
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
pkg=com.zeroagent.app
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

for kind in generate download; do
  token=$(openssl rand -hex 16)
  adb shell pm clear "$pkg" | grep -Fx Success
  args=(-e class "$pkg.SeaArtProcessStopTest" -e t07Token "$token" -e t07Case "$kind")
  adb shell am instrument -w "${args[@]}" -e t07Phase seed "$runner" &
  writer=$!
  old=
  for i in {1..45}; do
    old=$(adb shell run-as "$pkg" cat "files/$token" 2>/dev/null || true)
    [[ "$old" =~ ^[0-9]+$ ]] && break
    sleep 1
  done
  [[ "$old" =~ ^[0-9]+$ && "$(adb shell pidof "$pkg")" == "$old" ]]
  echo "$kind committed, dispatch entered pid=$old"
  adb shell am force-stop "$pkg"
  wait "$writer" || true # interrupted instrumentation is expected
  processes=$(adb shell ps -A -o PID,NAME)
  awk -v pid="$old" -v pkg="$pkg" 'NR>1 && ($1==pid || $2==pkg) {bad=1} END {exit (NR<2 || bad)}' <<< "$processes"
  echo "$kind pid=$old absent"
  adb shell am instrument -w "${args[@]}" -e t07Phase verify "$runner" | tee "$kind.log"
  grep -Fx 'OK (1 test)' "$kind.log"
  result=$(adb shell run-as "$pkg" cat "files/$token.done")
  [[ "$result" =~ ^[0-9]+\ calls=1\ retries=0\ importer=not_pending$ && "${result%% *}" != "$old" ]]
  echo "$kind verified pid=$result"
done
