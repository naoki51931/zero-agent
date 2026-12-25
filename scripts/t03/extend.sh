#!/usr/bin/env bash
set -eu
# Run from a temporary comparison tree after the unmodified run.
test "$(git rev-parse --show-toplevel)" = "$PWD"
f=scripts/t06/Journey.kt
test "$(git hash-object "$f")" = "$(git rev-parse 74852801dee4b3577abd8d7e695308feff7fa366:"$f")"
if [[ ${1:-} == B ]]; then
    sed -i "185s/awaiting_download/generation_result_unknown/" "$f"
fi
sed -i -e '/var selected =/i\    var selections = 0' -e 's/selected = url;/selections++; selected = url;/' -e '$d' "$f"
cat "$(dirname "$0")/probe.kts" >> "$f"
echo '}' >> "$f"
bash scripts/t06/run.sh
