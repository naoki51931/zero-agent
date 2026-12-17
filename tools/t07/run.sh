#!/usr/bin/env bash
set -euo pipefail
pkg=com.zeroagent.app.t07
[[ ${T07_DISPOSABLE:-} == yes && ${1:-} =~ ^emulator-[0-9]+$ ]]
device() { timeout 90 adb -s "$serial" "$@"; }
serial=$1
[[ $(device shell getprop ro.kernel.qemu) == 1 ]]
[[ $(device shell getprop ro.build.version.sdk) == 35 ]]
installed=$(device shell pm list packages -u "$pkg")
[[ -z $installed ]]
apk=app/build/outputs/apk
for file in "$apk/debug/app-debug.apk" "$apk/androidTest/debug/app-debug-androidTest.apk"; do
    expected=$pkg
    if [[ $file == *androidTest* ]]; then expected=$pkg.test; fi
    [[ $(apkanalyzer manifest application-id "$file") == "$expected" ]]
    manifest=$(apkanalyzer manifest print "$file")
    if grep -Eq 'android.permission.INTERNET|ChromeAssistService' <<< "$manifest"; then exit 1; fi
    device install "$file"
done

phase() {
    device shell am instrument -w -e class "com.zeroagent.app.T07Test#$1" \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
}
logs=$(mktemp -d)
echo "Instrumentation logs in $logs"
phase writeAndHold > "$logs/write" 2>&1 &
writer=$!
deadline=$((SECONDS + 60))
until grep -Eq '^T07 READY [1-9][0-9]*$' "$logs/write"; do
    if (( SECONDS >= deadline )) || ! kill -0 "$writer" 2>/dev/null; then
        cat "$logs/write"
        exit 1
    fi
    sleep 0.1 # host polling interval only
done
before=$(awk '/^T07 READY / {print $3}' "$logs/write")
[[ $before =~ ^[1-9][0-9]*$ && $(device shell pidof "$pkg") == "$before" ]]
device shell am force-stop "$pkg"
wait "$writer" || : # the writer is deliberately interrupted
processes=$(device shell ps -A -o PID,NAME)
awk -v p="$pkg" -v old="$before" '
    NR == 1 && $1 == "PID" && $2 == "NAME" { header=1 }
    $1 == 1 { init=1 }
    $1 == old || $2 == p { live=1 }
    END { exit !(header && init && !live) }
' <<< "$processes"
phase coldRead | tee "$logs/read"
grep -Fx 'OK (1 test)' "$logs/read"
after=$(awk '/^T07 RESTORED / {print $3}' "$logs/read")
[[ $after =~ ^[1-9][0-9]*$ && $after != "$before" ]]
echo "T07 $pkg PID $before -> absent -> $after, saved answer displayed"
