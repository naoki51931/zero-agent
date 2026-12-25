#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../.."
path=app/src/main/java/com/zeroagent/app/ChromeAssistService.kt
src=$path
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
case ${1:-} in
    main) rev=e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c ;;
    draft) rev=e07507bf23d5c65494c6d6319c3f8cee74faa193 ;;
    "") rev= ;;
    *) exit 2 ;;
esac
if [[ -n $rev ]]; then
    src=$tmp/service.txt
    git show "$rev:$path" > "$src"
fi
echo 'package android.graphics
class Rect { val isEmpty = false; fun centerX() = 1; fun centerY() = 2 }' > "$tmp/Rect.kt"
# Copy entire entry points, including proposal parsing, automatic execution and learning.
{
    sed '/^    \/\/ SERVICE/,$d' scripts/e08/Fixture.kt.in
    sed -n '/private val protectedWords =/p; /private var autoRunning =/,/private fun isSupportedScreen/p; /private fun analyze(/,/^    }$/p; /private fun clickApproved(/,/^    }$/p; /private fun visibleBrowserUrl(/,/^    }$/p; /private fun matchesFill(/,/^    }$/p; /private fun fillTarget(/,/^    }$/p' "$src"
    sed '1,/^    \/\/ SERVICE/d' scripts/e08/Fixture.kt.in
} > "$tmp/Probe.kt"
kotlinc -nowarn "$tmp"/*.kt -d "$tmp/classes"
kotlin -classpath "$tmp/classes" ProbeKt "$@"
