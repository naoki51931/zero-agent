#!/usr/bin/env bash
# From repository root, with Kotlin/JVM and java on PATH.
set -eu
dir=$(mktemp -d)
trap 'rm -f "$dir/Probe.kt" "$dir/probe.jar"; rmdir "$dir"' EXIT
python3 - "$dir/Probe.kt" <<'PY'
from pathlib import Path
import sys

source = Path("app/src/main/java/com/zeroagent/app/ChromeAssistService.kt").read_text()
template = Path("scripts/e04/Probe.kt.in").read_text()

def section(start, end):
    pos = source.index(start)
    return source[pos:source.index(end, pos)]

# Preserve the manual decision through dispatch. Substitute the Android sinks
# and omit the post-dispatch UI, learning and coroutine code.
for marker, code in {
    "// APPROVE": section("private fun clickApproved(", "            message?.text = if (success)"),
    "// CLICK": section("private fun clickNodeOrTap(", "        panel?.visibility"),
    "// STOP": section("proposedIndex = null; proposedAction = null; approve?.isEnabled = false", "\n"),
}.items():
    assert template.count(marker) == 1
    template = template.replace(marker, code)
Path(sys.argv[1]).write_text(template)
PY
kotlinc "$dir/Probe.kt" -d "$dir/probe.jar"
kotlin -classpath "$dir/probe.jar" ProbeKt
