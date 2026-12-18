#!/usr/bin/env bash
set -euo pipefail
[[ $PWD == "$RUNNER_TEMP/offline-smoke" ]]
apk=app/build/outputs/apk
for file in "$apk/debug/app-debug.apk" "$apk/androidTest/debug/app-debug-androidTest.apk"; do
  expected=com.zeroagent.app
  if [[ $file == *androidTest* ]]; then expected+=.test; fi
  [[ $(apkanalyzer manifest application-id "$file") == "$expected" ]]
  manifest=$(apkanalyzer manifest print "$file")
  if grep -Fq android.permission.INTERNET <<< "$manifest"; then exit 1; fi
  echo "Offline smoke verified $expected without INTERNET"
done
