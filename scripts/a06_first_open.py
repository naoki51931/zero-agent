"""Emit a standalone Kotlin probe. Run from the repository root, see AGENTS.md."""
from pathlib import Path
import re

src = Path("app/src/main/java/com/zeroagent/app")
home = (src / "MainActivity.kt").read_text()
settings = (src / "LocalSettings.kt").read_text()


def capture(pattern, source=home):
    match = re.search(pattern, source)
    if not match:
        raise ValueError(f"Review probe after source change: {pattern}")
    return match[1]


def initial(name):
    return capture(r"var " + name + r" by remember \{ mutableStateOf\((.*)\) \}")


# Keep the UI boundary explicit. No Android classes, effects or button bodies run.
card = capture(r"if \(([^\n]+)\) \{\s+ElevatedCard\(onClick = \{ planExpanded")
toggle = capture(r"ElevatedCard\(onClick = \{ (planExpanded = [^}]+) \}")
field = capture(r"OutlinedTextField\(\s+value = (\w+),\s+onValueChange = \{ followupAnswer")
expanded = capture(r"if \((\w+)\) \{\s+Text\(\"AIの提案\"")
label = capture(r'Text\(("Creator Agent: [^"]+")\)')
getter = capture(r"(fun get\(name: String, fallback: String.*)", settings)
print("""
class FakeSettings(val records: Map<String, Any>) {
    val prefs get() = this
    fun getString(key: String, fallback: String): String? = records[key] as? String ?: fallback
    %s
}

fun checkHome(settings: FakeSettings, expected: String?, hasCard: Boolean) {
    val status = %s
    val result = %s
    var planExpanded = %s
    val followupAnswer = %s
    val browserOpen = %s
    val card = %s
    fun visibleAnswer() = if (card && %s) %s else null
    check(%s == "Creator Agent: READY" && !browserOpen)
    check(card == hasCard && visibleAnswer() == null)
    if (card) { %s }
    check(visibleAnswer() == expected)
    if (card) { %s }
    check(visibleAnswer() == null)
}
""" % (getter, initial("status"), initial("result"), initial("planExpanded"),
       initial("followupAnswer"), initial("browserOpen"), card, expanded, field,
       label, toggle, toggle))
print(r'''
fun main() {
    val draft = "  架空の回答\n第二行🌱  "
    val plan = mapOf("lastPlan" to "仮の企画")
    val answer = mapOf("planFollowupDraft" to draft)
    for (interrupted in listOf(false, true)) {
        // Synthetic marker only. Home has no persisted planning status input.
        val marker = if (interrupted) mapOf("status" to "INTERRUPTED") else emptyMap()
        fun probe(row: Map<String, Any>, expected: String?, card: Boolean = true) =
            checkHome(FakeSettings(row + marker), expected, card)
        probe(plan + answer, draft)
        probe(plan, "")
        probe(plan + ("planFollowupDraft" to 17), "")
        probe(plan + ("planFollowupDraft" to " "), " ")
        probe(answer, null, false)
        probe(answer + ("lastPlan" to " "), null, false)
        probe(emptyMap(), null, false)
        println("interrupted marker=$interrupted, 7 checks passed")
    }
}
''')
