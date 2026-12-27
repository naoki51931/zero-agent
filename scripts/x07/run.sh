#!/usr/bin/env bash
# Run from repository root. Supply Kotlin compiler + runtime, JUnit 4,
# Hamcrest and org.json via CP. Optionally pass a baseline source checkout.
set -eu
m=${1:-.}/app/src/main/java/com/zeroagent/app
t=app/src/test/java/com/zeroagent/app
out=$(mktemp -d)
trap 'rm -f "$out/tests.jar" && rmdir "$out"' EXIT
extra=()
classes=()
if [[ -f "$m/PostArrayReader.kt" ]]; then
    extra+=("$m/PostArrayReader.kt" "$t/PopularPostMemoryTest.kt")
    classes+=(com.zeroagent.app.PopularPostMemoryTest)
fi
java -cp "$CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$CP" -d "$out/tests.jar" \
    "$m"/{XPostRecordEvidence,XImageAssociationGuard,XAccessibilityCollector,PopularPostMemory,XPostExtractor}.kt \
    "$t"/{XPostRecordEvidence,XImageAssociationGuard,X07Url}Test.kt scripts/x07/*.kt "${extra[@]}"
if [[ $# -gt 0 ]]; then export BASELINE=1; fi
java -cp "$CP:$out/tests.jar" com.zeroagent.app.ProbeKt
java -cp "$CP:$out/tests.jar" org.junit.runner.JUnitCore com.zeroagent.app.{XPostRecordEvidence,XImageAssociationGuard,X07Url}Test "${classes[@]}"
