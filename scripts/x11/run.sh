#!/bin/bash
set -eu
cd "$(dirname "$0")"
d=../../app/src/main/java/com/zeroagent/app
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
kotlinc *.kt "$d"/X{AccessibilityCollector,ImageAssociationGuard,PostRecordEvidence}.kt -d "$tmp"
kotlin -cp "$tmp" com.zeroagent.app.ProbeKt "$@"
