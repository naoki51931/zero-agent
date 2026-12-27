#!/usr/bin/env bash
# Isolated source copies only. A reproduced unsafe write is not a passing safety check.
set -euo pipefail
cd "$(dirname "$0")/../.."
rev=9cf6f40ce6c95c6b2a3b004e90aa11cd51454205
service=app/src/main/java/com/zeroagent/app/ChromeAssistService.kt
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive "$rev" "$service" scripts/e08 | tar -x -C "$tmp"
cd "$tmp"
fixture=scripts/e08/Fixture.kt.in
sed -i '/^fun main(/,$d' "$fixture"
cat >>"$fixture" <<'KOTLIN'
fun main() {
    val faults = listOf("clean", "password", "other", "duplicate", "no-child",
        "heading", "no-label", "no-id", "no-url", "reuse")
    for (auto in listOf(false, true)) for (size in listOf(501, 800)) {
        for (fault in faults) {
            val f = Fixture()
            repeat(size - 3) { f.root.children += AccessibilityNodeInfo().apply { isEditable = false } }
            val tail = f.root.children.last()
            val other = AccessibilityNodeInfo("Search", f.field.viewIdResourceName)
            when (fault) {
                "password" -> tail.isPassword = true
                "other" -> {
                    tail.text = "Search"
                    tail.isEditable = true
                    tail.viewIdResourceName = "fixture:id/other"
                }
                "duplicate" -> tail.viewIdResourceName = f.field.viewIdResourceName
                "no-child" -> f.root.missingChild = size - 2
                "heading" -> {
                    tail.text = "old"
                    f.duringModel = { tail.text = "new" }
                }
                // The fake selector is always zero. Removing the field from the inventory
                // makes the URL bar the first candidate; count it separately.
                "no-label" -> f.field.text = ""
                "no-id" -> f.field.viewIdResourceName = null
                "no-url" -> f.url.text = ""
                "reuse" -> {
                    other.source = f.field.source
                    f.duringModel = { f.root.children[0] = other; f.field.destination = { other } }
                }
            }
            f.run(auto) {}
            val observed = listOf(f.field.writes.size, other.writes.size, f.url.writes.size, f.successes)
            println("$auto $size $fault ${observed.joinToString("/")}")
            val expected = when (fault) {
                "clean", "password", "other", "heading" -> listOf(1, 0, 0, 1)
                "no-label" -> listOf(0, 0, 1, 1)
                "reuse" -> listOf(0, 1, 0, 1)
                else -> listOf(0, 0, 0, 0)
            }
            check(observed == if (System.getenv("G7_LIMIT") == "500") listOf(0, 0, 0, 0) else expected)
        }
    }
}
KOTLIN
for limit in 500 1024; do
    echo "limit=$limit"
    sed -i "s/var remaining = 500/var remaining = $limit/" "$service"
    G7_LIMIT=$limit bash scripts/e08/check.sh
done
