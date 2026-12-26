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
    g7) rev=87e0062af4cd63a2e14fc53817677f3e71ca8eef ;;
    "") rev= ;;
    *) exit 2 ;;
esac
if [[ -n $rev ]]; then
    src=$tmp/service.txt
    git show "$rev:$path" > "$src"
fi
echo 'package android.graphics
class Rect { var left = 0; val isEmpty = false; fun centerX() = 1; fun centerY() = 2 }' > "$tmp/Rect.kt"
# Copy entire entry points, including proposal parsing, automatic execution and learning.
{
    sed '/^    \/\/ SERVICE/,$d' scripts/e08/Fixture.kt.in
    sed -n '/private val protectedWords =/p; /private var autoRunning =/,/private fun isSupportedScreen/p; /private fun analyze(/,/^    }$/p; /private fun clickApproved(/,/^    }$/p; /private fun visibleBrowserUrl(/,/^    }$/p; /private fun matchesFill(/,/^    }$/p; /private fun fillTarget(/,/^    }$/p' "$src"
    sed '1,/^    \/\/ SERVICE/d' scripts/e08/Fixture.kt.in
} > "$tmp/Probe.kt"
if [[ ${1:-} == g7 ]]; then
    # Only the temporary probe gets a hypothetical handoff before proposal publication.
    sed -i '/^    fun rememberOutcome(/,/^    }$/d
        /proposedAction = action/i\                    if (handoff && action.type == "fill") { stop(); return@launch }
        /^fun main(/,$d' "$tmp/Probe.kt"
    sed -n '/^private fun compatibility/,$p' scripts/e08/Fixture.kt.in >> "$tmp/Probe.kt"
    cat scripts/e08/G7.kt.in >> "$tmp/Probe.kt"
    sed -n '/private fun rememberOutcome(/,/^    }$/p' "$src" > "$tmp/record"
    # Run the actual window-state branch, with app-specific panels and SeaArt absent.
    cat >> "$tmp/record" <<'KOTLIN'
    private var browserTransitionToken = 0
    private var chromeActive = true
    private var browserConsentShown = true
    private val panel: Fixture? = null
    private val consentPanel: Fixture? = null
    private val minimizeForResearch: (() -> Unit)? = null
    private val packageName = "fixture"
    var visibility = 0
    fun windowNotice() {
        val event = AccessibilityEvent("com.android.chrome")
KOTLIN
    sed -n '/^        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return$/,/^    }$/p' "$src" >> "$tmp/record"
    echo 'package android.view
object View { const val GONE = 8; const val VISIBLE = 0 }' > "$tmp/View.kt"
    sed -i "/^    var successes = 0/r $tmp/record" "$tmp/Probe.kt"
    sed -i '/fun stop() {/s/{/{ proposedFill = null;/' "$tmp/Probe.kt"
fi
kotlinc -nowarn "$tmp"/*.kt -d "$tmp/classes"
kotlin -classpath "$tmp/classes" ProbeKt "$@"
