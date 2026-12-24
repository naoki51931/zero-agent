#!/usr/bin/env bash
# Offline JVM fixture. Supply a Kotlin 2.0.21 compiler classpath including coroutines.
set -eu
cd "$(dirname "$0")/../.."
src=app/src/main/java/com/zeroagent/app
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
sed -n '
    /^    private var xResearchWindow/,/^    }$/p
    /^    private fun xSearchObservation/,/^    private val xVerifiedMemory/{ /private val xVerifiedMemory/!p; }
    /^    private fun xLabel(/,+1p
    /^    private fun xEvidenceLabels(/,/^    }$/p
    /^    private fun hasRelevantResult(/,+1p
    /^    private fun xCollect(/,/^    }$/p
    /^    private fun xNodes(/,/^    }$/p
    /^    private inline fun <T> withXSearchNodes(/,/^    }$/p
    /^    private fun xResultDestination(/,+1p
    /^    private val xVerifiedMemory /p
    /^    private fun xCollectVerified(/,/^    }$/p
    /^    private fun scrollXResults(/,/^    }$/p
    /^    private fun startXResearch()/,/^    }$/p
' "$src/ChromeAssistService.kt" > "$work/entry"
{
    echo 'package com.zeroagent.app'
    echo 'object XAccessibilityCollector {'
    sed -n '/^    internal fun collectVerified(/,/^    }$/p' "$src/XAccessibilityCollector.kt"
    echo '}'
} > "$work/Collector.kt"
sed "/START_X_RESEARCH/r $work/entry" scripts/x13/FakeService.kt.in > "$work/Fake.kt"
java -cp "${KOTLIN_CP:?Set KOTLIN_CP to local compiler and runtime jars}" \
    org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn \
    -cp "$KOTLIN_CP" -d "$work/test.jar" "$work/Fake.kt" "$work/Collector.kt" \
    "$src"/X{SearchEvidence,PostRecordEvidence,ResultRecovery,SearchNavigation}.kt
java -cp "$work/test.jar:$KOTLIN_CP" com.zeroagent.app.FakeKt
