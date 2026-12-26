#!/usr/bin/env bash
# Kotlin 2.0.21 and org.json:json:20240303, supplied locally.
set -eu
cd "$(dirname "$0")"
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
src=../../app/src/main/java/com/zeroagent/app
{
  cat Fixture.kt.in
  sed -n '/^    private val supportedPackages/,/^    private fun isSupportedScreen/p; /^    private val protectedWords =/p; /^    private fun analyze(/,/^    }$/p; /^    private fun clickApproved(/,/^    }$/p' "$src/ChromeAssistService.kt"
  echo '}'
  grep '^data class BrowserAction(' "$src/BrowserAgent.kt"
} > "$d/Test.kt"
echo 'package android.graphics
class Rect { val isEmpty=false; fun centerX()=10; fun centerY()=10 }' > "$d/Rect.kt"
if [[ ${1:-} == g7 ]]; then
  python3 instrument.py "$d/Test.kt"
  cp ../../app/src/test/java/com/zeroagent/app/OnceSearch.kt "$d/"
fi
kotlinc "$d"/*.kt -cp "${JSON_JAR:?}" -d "$d/classes"
kotlin -cp "$d/classes:$JSON_JAR" TestKt
