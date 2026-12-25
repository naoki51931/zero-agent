#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../.."
src=app/src/main/java/com/zeroagent/app/ChromeAssistService.kt
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
echo 'package android.graphics
class Rect { val isEmpty = false; fun centerX() = 1; fun centerY() = 2 }' > "$tmp/Rect.kt"
# Copy entire entry points, including proposal parsing, automatic execution and learning.
{
    sed '/^    \/\/ SERVICE/,$d' scripts/e08/Fixture.kt.in
    sed -n '/private val protectedWords =/p; /private var autoRunning =/,/private fun isSupportedScreen/p; /private fun analyze(/,/^    }$/p; /private fun clickApproved(/,/^    }$/p; /private fun visibleBrowserUrl(/,/^    }$/p; /private fun matchesFill(/,/^    }$/p; /private fun fillTarget(/,/^    }$/p' "$src"
    sed '1,/^    \/\/ SERVICE/d' scripts/e08/Fixture.kt.in
} > "$tmp/Probe.kt"
kotlinc -nowarn "$tmp"/*.kt -d "$tmp/classes"
kotlin -classpath "$tmp/classes" ProbeKt
