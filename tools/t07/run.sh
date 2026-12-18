#!/usr/bin/env bash
set -euo pipefail
stage=guard
trap 'rc=$?; if (( rc != 0 )); then echo "T07 FAIL stage=$stage rc=$rc" >&2; fi' EXIT
pkg=com.zeroagent.app.t07
[[ ${T07_DISPOSABLE:-} == yes && ${1:-} =~ ^emulator-[0-9]+$ ]]
device() { timeout 90 adb -s "$serial" "$@"; }
serial=$1
[[ $(device shell getprop ro.kernel.qemu) == 1 ]]
[[ $(device shell getprop ro.build.version.sdk) == 35 ]]
installed=$(device shell pm list packages -u "$pkg")
[[ -z $installed ]]
stage=apk
apk=app/build/outputs/apk
for file in "$apk/debug/app-debug.apk" "$apk/androidTest/debug/app-debug-androidTest.apk"; do
    expected=$pkg
    if [[ $file == *androidTest* ]]; then expected=$pkg.test; fi
    [[ $(apkanalyzer manifest application-id "$file") == "$expected" ]]
    manifest=$(apkanalyzer manifest print "$file")
    if grep -Eq 'android.permission.INTERNET|ChromeAssistService|BIND_ACCESSIBILITY_SERVICE' <<< "$manifest"; then exit 1; fi
done
stage=install
for file in "$apk/debug/app-debug.apk" "$apk/androidTest/debug/app-debug-androidTest.apk"; do
    device install "$file"
done

phase() {
    device shell am instrument -w -e class "com.zeroagent.app.T07Test#$1" \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
}
logs=$(mktemp -d)
echo "Instrumentation logs in $logs"
stage=write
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
stage=stop
echo "T07 live PID=$before"
device shell am force-stop "$pkg"
stage=writer-exit
rc=0
wait "$writer" || rc=$?
echo "T07 interrupted writer rc=$rc"
[[ $rc == 0 || $rc == 1 ]]
if grep -Eq 'FAILURES!!!|AssertionError|Host did not stop' "$logs/write"; then exit 1; fi
# force-stop can return before the old PID has been reaped.
stage=absence
deadline=$((SECONDS + 10))
while :; do
    processes=$(device shell ps -A -o PID,NAME)
    state=$(awk -v p="$pkg" -v old="$before" '
        NR == 1 && $1 == "PID" && $2 == "NAME" { header=1 }
        $1 == 1 { init=1 }
        $1 == old { live=1 }
        $2 == p && $1 != old { restarted=1 }
        END {
            if (!header || !init) exit 2
            if (restarted) exit 3
            print live ? "waiting" : "absent"
        }
    ' <<< "$processes")
    (( SECONDS < deadline )) || exit 1
    if [[ $state == absent ]]; then break; fi
    echo "T07 waiting for PID=$before to disappear"
    sleep 0.2
done
echo "T07 absent PID=$before"
stage=restore
phase coldRead | tee "$logs/read"
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED|Process crashed' "$logs/read"; then exit 1; fi
grep -Fx 'OK (1 test)' "$logs/read"
after=$(awk '/^T07 RESTORED [1-9][0-9]*$/ {print $3}' "$logs/read")
[[ $after =~ ^[1-9][0-9]*$ && $after != "$before" ]]
echo "T07 PASS $pkg PID $before -> absent -> $after, saved answer displayed"
