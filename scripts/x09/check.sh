#!/usr/bin/env bash
# Offline JVM fixture. Supply a Kotlin 2.0.21 compiler classpath including coroutines.
set -eu
cd "$(dirname "$0")/../.."
src=app/src/main/java/com/zeroagent/app
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
sed -n '/^    private fun startXResearch()/,/^    }$/p' "$src/ChromeAssistService.kt" > "$work/entry"
sed "/START_X_RESEARCH/r $work/entry" scripts/x09/FakeService.kt.in > "$work/Fake.kt"
java -cp "${KOTLIN_CP:?Set KOTLIN_CP to local compiler and runtime jars}" \
    org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn \
    -cp "$KOTLIN_CP" -d "$work/test.jar" "$work/Fake.kt" \
    "$src"/X{SearchEvidence,PostRecordEvidence,ResultRecovery,SearchNavigation,ScrollRecovery}.kt
java -cp "$work/test.jar:$KOTLIN_CP" com.zeroagent.app.FakeKt
