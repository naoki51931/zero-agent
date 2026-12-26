#!/bin/bash
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
d=../../../app/src/main/java/com/zeroagent/app
cp "$d"/X{AccessibilityCollector,ImageAssociationGuard,PostRecordEvidence,LocalImageAssociations}.kt "$tmp"
if [ -f "$d/XCaptureGate.kt" ]; then cp "$d/XCaptureGate.kt" "$tmp"; fi
python3 extract.py "$d/ChromeAssistService.kt" > "$tmp/Caller.kt"
cp=$(dirname "$(command -v kotlinc)")/../lib/kotlinx-coroutines-core-jvm.jar:${JSON_JAR:?set absolute path to org.json jar}
kotlinc -cp "$cp" ../*.kt *.kt "$tmp"/*.kt -d "$tmp/out"
kotlin -cp "$tmp/out:$cp" com.zeroagent.app.DelayKt
