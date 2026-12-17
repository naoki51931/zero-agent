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


# Keep the UI boundary explicit. No Android classes, effects or external actions run.
card = capture(r"if \(([^\n]+)\) \{\s+ElevatedCard\(onClick = \{ planExpanded")
toggle = capture(r"ElevatedCard\(onClick = \{ (planExpanded = [^}]+) \}")
field = capture(r"OutlinedTextField\(\s+value = (\w+),\s+onValueChange = \{ followupAnswer")
expanded = capture(r"if \((\w+)\) \{\s+Text\(\"AIの提案\"")
label = capture(r'Text\(("Creator Agent: [^"]+")\)')
getter = capture(r"(fun get\(name: String, fallback: String.*)", settings)
# Run the actual fallback branch with text and click collectors in place of Compose.
fallback = capture(r"(?s)(else if \(followupAnswer.*?\n                \})\n                if \(guideMessage")
state = capture(r"var showUnlinkedAnswer by remember\(followupAnswer\) \{ mutableStateOf\((\w+)\) \}", fallback)
fallback = re.sub(r"var showUnlinkedAnswer by remember[^\n]+", "", fallback)
print("""
class FakeSettings(val records: Map<String, Any>) {
    val prefs get() = this
    fun getString(key: String, fallback: String): String? = records[key] as? String ?: fallback
    %s
}

fun checkHome(settings: FakeSettings, expected: String?, hasCard: Boolean, unlinked: String?) {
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

    var showUnlinkedAnswer = %s
    val texts = mutableListOf<String>()
    var click: (() -> Unit)? = null
    fun Text(body: String) { texts.add(body) }
    fun OutlinedButton(onClick: () -> Unit, content: () -> Unit) {
        check(click == null)
        click = onClick
        content()
    }
    fun render() {
        texts.clear()
        click = null
        if (card) { /* checked above */ } %s
    }
    render()
    if (unlinked == null) {
        check(click == null && texts.isEmpty())
    } else {
        val closed = listOf("未関連付けの回答下書きを確認")
        check(texts == closed)
        repeat(2) {
            checkNotNull(click).invoke()
            render()
            check(texts == listOf("下書きを閉じる", "未関連付けの回答下書き（読み取り専用）", unlinked))
            checkNotNull(click).invoke()
            render()
            check(texts == closed)
        }
    }
}
""" % (getter, initial("status"), initial("result"), initial("planExpanded"),
       initial("followupAnswer"), initial("browserOpen"), card, expanded, field,
       label, toggle, toggle, state, fallback))
print(r'''
fun main() {
    val draft = "  架空の回答\n第二行🌱  "
    val plan = mapOf("lastPlan" to "仮の企画")
    val answer = mapOf("planFollowupDraft" to draft)
    for (interrupted in listOf(false, true)) {
        // Synthetic marker only. Home has no persisted planning status input.
        val marker = if (interrupted) mapOf("status" to "INTERRUPTED") else emptyMap()
        fun probe(row: Map<String, Any>, expected: String?, card: Boolean = true, unlinked: String? = null) =
            checkHome(FakeSettings(row + marker), expected, card, unlinked)
        probe(plan + answer, draft)
        probe(plan, "")
        probe(plan + ("planFollowupDraft" to 17), "")
        probe(plan + ("planFollowupDraft" to " "), " ")
        probe(answer, null, false, draft)
        probe(answer + ("lastPlan" to ""), null, false, draft)
        probe(mapOf("planFollowupDraft" to ""), null, false)
        probe(mapOf("planFollowupDraft" to "  "), null, false)
        probe(mapOf("planFollowupDraft" to 17), null, false)
        probe(answer + ("lastPlan" to " "), null, false, draft)
        probe(emptyMap(), null, false)
        println("interrupted marker=$interrupted, 11 checks passed")
    }
}
''')
