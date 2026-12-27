#!/usr/bin/env bash
# Run from the repository root with Kotlin/JVM 2.0.21. No Android or external service.
set -eu
out=$(mktemp -d)
trap 'rm -f "$out/s06.jar"; rmdir "$out"' EXIT
src=app/src/main/java/com/zeroagent/app
kotlinc -jvm-target 17 scripts/s06/*.kt \
    "$src"/SeaArt{AndroidFlow,AuthGate,GenerationEvidence,IrreversibleStep}.kt \
    -include-runtime -d "$out/s06.jar"
java -jar "$out/s06.jar"
