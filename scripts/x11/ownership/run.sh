#!/bin/bash
set -eu
cd "$(dirname "$0")"
d=${SOURCE:-../../../app/src/main/java/com/zeroagent/app}
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 extract.py "$d" "$tmp"
cp=$(dirname "$(command -v kotlinc)")/../lib/kotlinx-coroutines-core-jvm.jar:${JSON_JAR:?absolute org.json jar}
kotlinc -cp "$cp" ../Rect.kt ../delay/{Context,Display,Uri}.kt *.kt "$tmp"/*.kt \
    "$d"/X{AccessibilityCollector,ImageAssociationGuard,PostRecordEvidence,LocalImageAssociations,CaptureGate,SearchEvidence}.kt -d "$tmp/out"
kotlin -cp "$tmp/out:$cp" com.zeroagent.app.OwnershipKt "$@"
