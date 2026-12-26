package com.zeroagent.app.shadowtest

import com.zeroagent.app.XSearchEvidence
import com.zeroagent.app.XSearchEvidence.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Frozen value definitions from #284 at 2aad50c. No script classpath or runner.
internal const val APP = "com.twitter.android"
internal const val ID = "$APP:id/"
internal const val HEADER = ID + "search_results_header"

internal enum class Surface { CONTENT, NOTIFICATION, AUTH }
internal enum class Interrupt { NONE, STOP, CANCEL }
internal class Field
internal data class Ref(val field: Field, val id: String = ID + "search_src_text",
                        val x: Int = 40, val y: Int = 20)

internal data class ReadFrame(
    val nodes: List<Node>, val ref: Ref, val tick: Int, val obs: Int?,
    val job: Int = 1, val gen: Int = 2, val request: Int = 3,
    val epoch: Int = 5, val version: Int = 6, val pkg: String = APP,
    val window: Int = 7, val foreground: Boolean = true, val locked: Boolean = false,
    val surface: Surface = Surface.CONTENT, val query: String = "猫",
    val complete: Boolean = true, val owner: Boolean = true, val consent: Boolean = true
)

internal data class Input(
    val field: Field, val first: ReadFrame, val last: ReadFrame,
    val gates: List<Interrupt> = List(3) { Interrupt.NONE }
)

internal data class Outcome(val published: String?, val reason: String, val reads: Int)

private fun invalid(f: ReadFrame, field: Field, previous: ReadFrame?): String? = when {
    !f.owner -> "OWNER"
    !f.consent -> "CONSENT"
    f.job != 1 -> "JOB"
    f.gen != 2 -> "GEN"
    f.request != 3 -> "REQUEST"
    f.query != "猫" -> "QUERY"
    f.epoch != 5 -> "EPOCH"
    f.version != 6 -> "VERSION"
    f.pkg != APP -> "APP"
    f.window != 7 -> "WINDOW"
    !f.foreground -> "BACKGROUND"
    f.locked -> "LOCK"
    f.surface != Surface.CONTENT -> f.surface.name
    f.ref.field !== field -> "FIELD"
    f.obs == null -> "MISSING"
    previous != null && f.obs == previous.obs -> "REUSE"
    f.obs != (if (previous == null) 4 else 8) -> "TICKET"
    previous != null && f.ref === previous.ref -> "REF"
    !f.complete -> "PARTIAL"
    f.tick >= 110 -> "EXPIRED"
    f.tick < (previous?.tick ?: 100) -> "BACKWARD"
    previous != null && f.tick == previous.tick -> "TIE"
    else -> null
}

// Closed fixture vocabulary. Never consult destination or its parsing helpers.
private val resultIds = setOf(HEADER, ID + "search_results_title", ID + "search_results_query")
private val emptyIds = setOf(ID + "search_results_empty", ID + "search_empty_state")
private val blocked = setOf("tweet_compose", "tweet_composer", "tweet_content", "dm_composer",
    "message_input", "login_password", "password", "login_button", "signup_button", "sign_in_button")
    .map { ID + it }.toSet()

private fun meaning(label: String): String = when (label) {
    "「猫」の検索結果", "検索結果: 猫", "Search results matching 猫" -> "RESULTS"
    "「猫」の検索結果はありません。", "No results matching 猫" -> "EMPTY"
    "検索結果：猫", "Search results for 猫" -> "RESULTS"
    "No results for 猫" -> "EMPTY"
    "検索結果：犬" -> "OTHER"
    else -> "UNKNOWN"
}


private fun cases(): Map<String, Input> {
    val a = Field()
    val b = Field()
    val ja = Node(HEADER, text = "検索結果：猫")
    val en = ja.copy(text = "Search results for 猫")
    val dog = ja.copy(text = "検索結果：犬")
    val empty = Node(ID + "search_results_empty", text = "No results for 猫")
    val first = ReadFrame(listOf(ja), Ref(a), 100, 4)
    val last = ReadFrame(listOf(ja.copy()), Ref(a), 101, 8)
    fun same(vararg nodes: Node) = Input(a, first.copy(nodes = nodes.toList()),
        last.copy(nodes = nodes.map { it.copy() }))
    fun end(frame: ReadFrame) = Input(a, first, frame)
    fun interrupt(at: Int, signal: Interrupt) = Input(a, first, last,
        List(3) { if (at == it) signal else Interrupt.NONE })
    return mapOf(
        "ja" to same(ja),
        "en" to same(en),
        "duplicate" to same(ja, en),
        "empty" to same(empty),
        "other" to same(dog),
        "mixed" to same(ja, dog),
        "both" to same(ja, empty),
        "hidden" to same(ja.copy(visible = false)),
        "body" to same(ja.copy(resourceId = ID + "post_body")),
        "password" to same(ja, Node(password = true)),
        "focus" to same(ja, Node(ID + "search_src_text", editable = true, focused = true)),
        "editable" to same(ja.copy(editable = true)),
        "foreign" to same(ja.copy(resourceId = "other:id/search_results_header")),
        "unknown" to same(ja.copy(description = "???")),
        "kind" to same(ja.copy(resourceId = empty.resourceId)),
        "swap" to end(last.copy(ref = Ref(b))),
        "swapChanged" to end(last.copy(ref = Ref(b), nodes = listOf(en))),
        "changed" to end(last.copy(nodes = listOf(en))),
        "window" to end(last.copy(window = 9)),
        "app" to end(last.copy(pkg = "other")),
        "background" to end(last.copy(foreground = false)),
        "notification" to end(last.copy(surface = Surface.NOTIFICATION)),
        "lock" to end(last.copy(locked = true)),
        "auth" to end(last.copy(surface = Surface.AUTH)),
        "version" to end(last.copy(version = 5)),
        "epoch" to end(last.copy(epoch = 4)),
        "gen" to end(last.copy(gen = 3)),
        "job" to end(last.copy(job = 2)),
        "request" to end(last.copy(request = 4)),
        "query" to end(last.copy(query = "犬")),
        "reuse" to end(last.copy(obs = 4)),
        "missing" to end(last.copy(obs = null)),
        "missingFirst" to Input(a, first.copy(obs = null), last),
        "unissued" to end(last.copy(obs = 9)),
        "ref" to end(last.copy(ref = first.ref)),
        "partial" to end(last.copy(complete = false)),
        "partialFirst" to Input(a, first.copy(complete = false), last),
        "expired" to end(last.copy(tick = 110)),
        "backward" to end(last.copy(tick = 99)),
        "tie" to end(last.copy(tick = 100)),
        "owner" to end(last.copy(owner = false)),
        "consent" to end(last.copy(consent = false)),
        "stop0" to interrupt(0, Interrupt.STOP),
        "stop1" to interrupt(1, Interrupt.STOP),
        "stop2" to interrupt(2, Interrupt.STOP),
        "cancel0" to interrupt(0, Interrupt.CANCEL),
        "cancel1" to interrupt(1, Interrupt.CANCEL),
        "cancel2" to interrupt(2, Interrupt.CANCEL)
    )
}

private fun Input.snapshot() = copy(
    first = first.copy(nodes = first.nodes.map { it.copy() }),
    last = last.copy(nodes = last.nodes.map { it.copy() }),
    gates = gates.toList()
)


// id, old destination, published shadow (- = none), reason, TREE reads
internal val expected = """
ja RESULTS RESULTS OK 2
en RESULTS RESULTS OK 2
duplicate RESULTS RESULTS OK 2
empty EMPTY EMPTY OK 2
other UNCONFIRMED - OTHER 1
mixed UNCONFIRMED - MIXED 1
both UNCONFIRMED - MIXED 1
hidden UNCONFIRMED - ABSENT 1
body UNCONFIRMED - ABSENT 1
password UNCONFIRMED - PASSWORD 1
focus UNCONFIRMED - FOCUS 1
editable UNCONFIRMED - ABSENT 1
foreign UNCONFIRMED - ABSENT 1
unknown RESULTS - UNKNOWN 1
kind RESULTS - KIND 1
swap RESULTS - FIELD 2
swapChanged RESULTS - FIELD 2
changed RESULTS - CHANGED 2
window RESULTS - WINDOW 2
app RESULTS - APP 2
background RESULTS - BACKGROUND 2
notification RESULTS - NOTIFICATION 2
lock RESULTS - LOCK 2
auth RESULTS - AUTH 2
version RESULTS - VERSION 2
epoch RESULTS - EPOCH 2
gen RESULTS - GEN 2
job RESULTS - JOB 2
request RESULTS - REQUEST 2
query RESULTS - QUERY 2
reuse RESULTS - REUSE 2
missing RESULTS - MISSING 2
missingFirst RESULTS - MISSING 1
unissued RESULTS - TICKET 2
ref RESULTS - REF 2
partial RESULTS - PARTIAL 2
partialFirst RESULTS - PARTIAL 1
expired RESULTS - EXPIRED 2
backward RESULTS - BACKWARD 2
tie RESULTS - TIE 2
owner RESULTS - OWNER 2
consent RESULTS - CONSENT 2
stop0 RESULTS - STOP 0
stop1 RESULTS - STOP 1
stop2 RESULTS - STOP 2
cancel0 RESULTS - CANCEL 0
cancel1 RESULTS - CANCEL 1
cancel2 RESULTS - CANCEL 2
""".trim().lines()


// Independent single-frame projection of the initial vocabulary for stable pairs only.
private fun initial(nodes: List<Node>): String? {
    require(nodes.all { it.visible && !it.password && !it.editable && !it.focused })
    val marker = nodes.singleOrNull {
        it.resourceId == HEADER || it.resourceId == ID + "search_results_empty"
    } ?: return null
    return when {
        marker.resourceId == HEADER && marker.text in listOf("検索結果：猫", "Search results for 猫") -> "RESULTS"
        marker.resourceId == ID + "search_results_empty" && marker.text == "No results for 猫" -> "EMPTY"
        else -> null
    }
}

// Two supplied values only. No callbacks, Android objects, operations or service.
private fun compare(pair: Input): Outcome {
    fun hold(reason: String, count: Int) = Outcome(null, reason, count)
    var firstLabels: Set<Pair<String, String>>? = null
    var answer: String? = null
    for (index in 0..1) {
        val gate = pair.gates[index]
        if (gate != Interrupt.NONE) return hold(gate.name, index)
        val frame = if (index == 0) pair.first else pair.last
        val count = index + 1
        invalid(frame, pair.field, if (index == 0) null else pair.first)?.let { return hold(it, count) }
        val visible = frame.nodes.filter { it.visible }
        if (visible.any { it.password }) return hold("PASSWORD", count)
        if (visible.any { it.resourceId in blocked }) return hold("BLOCKED", count)
        if (visible.any { it.focused && it.editable }) return hold("FOCUS", count)
        val labels = mutableSetOf<Pair<String, String>>()
        for (node in visible) {
            val id = node.resourceId
            if (node.editable || (id !in resultIds && id !in emptyIds)) continue
            val values = listOf(node.text, node.description).filterNot { it.isBlank() }
            for (value in values.ifEmpty { listOf("") }) labels.add(id to value)
        }
        if (labels.isEmpty()) return hold("ABSENT", count)
        val kinds = labels.map { meaning(it.second) }.distinct()
        if ("UNKNOWN" in kinds) return hold("UNKNOWN", count)
        if (kinds.size > 1) return hold("MIXED", count)
        answer = kinds.single()
        if (answer == "OTHER") return hold("OTHER", count)
        if (labels.any { (it.first in resultIds) != (answer == "RESULTS") }) return hold("KIND", count)
        if (index == 1 && firstLabels != labels) return hold("CHANGED", count)
        firstLabels = labels
    }
    val finalGate = pair.gates[2]
    return if (finalGate == Interrupt.NONE) Outcome(answer, "OK", 2) else hold(finalGate.name, 2)
}

class XShadowValueTest {
    private fun verify(input: Input, old: String, published: String?, reason: String, reads: Int, id: String): Outcome {
        val before = input.snapshot()
        assertEquals(id, old, XSearchEvidence.destination(input.first.nodes, input.first.query).name)
        val actual = compare(input)
        assertEquals(id, Outcome(published, reason, reads), actual)
        assertEquals(id, before, input)
        return actual
    }

    @Test fun original48() {
        val inputs = cases()
        assertEquals(48, inputs.size)
        assertEquals(inputs.keys.toList(), expected.map { it.substringBefore(' ') })
        val baseline = inputs.mapValues { it.value.snapshot() }
        var comparisons = 0
        var released = 0
        var held = 0
        var readsTotal = 0
        val orders = listOf(expected, expected.reversed())
        repeat(100) { round ->
            for ((direction, rows) in orders.withIndex()) {
                for (row in rows) {
                    val (id, old, value, reason, reads) = row.split(' ')
                    val actual = verify(inputs.getValue(id), old, value.takeUnless { it == "-" },
                        reason, reads.toInt(), "$round/$direction/$id")
                    comparisons++
                    readsTotal += actual.reads
                    if (actual.published == null) held++ else released++
                }
                assertEquals(baseline, inputs)
            }
        }
        assertEquals(9600, comparisons)
        assertEquals(800, released)
        assertEquals(8800, held)
        assertEquals(15400, readsTotal)
    }

    private val base = cases().getValue("ja")
    private fun stable(nodes: List<Node>) = base.copy(first = base.first.copy(nodes = nodes),
        last = base.last.copy(nodes = nodes.map { it.copy() }))

    @Test fun recoverNormalVariants() {
        val rows = listOf(
            Triple("search_results_title", "検索結果：猫", "RESULTS"),
            Triple("search_results_query", "Search results for 猫", "RESULTS"),
            Triple("search_results_header", "「猫」の検索結果", "RESULTS"),
            Triple("search_results_header", "検索結果: 猫", "RESULTS"),
            Triple("search_results_header", "Search results matching 猫", "RESULTS"),
            Triple("search_empty_state", "No results for 猫", "EMPTY"),
            Triple("search_results_empty", "「猫」の検索結果はありません。", "EMPTY"),
            Triple("search_results_empty", "No results matching 猫", "EMPTY")
        )
        for ((id, text, target) in rows) {
            val nodes = listOf(Node(ID + id, text = text))
            assertEquals(text, null, initial(nodes))
            verify(stable(nodes), target, target, "OK", 2, id + text)
        }
    }

    @Test fun rejectVisibleBlockedIdsOnEitherRead() {
        for (id in listOf("login_button", "tweet_compose", "dm_composer", "message_input",
            "signup_button", "sign_in_button", "tweet_composer", "tweet_content", "login_password", "password")) {
            val nodes = base.first.nodes + Node(ID + id)
            assertTrue(id, XSearchEvidence.isBlocked(nodes))
            assertEquals(id, "RESULTS", initial(nodes))
            verify(stable(nodes), "UNCONFIRMED", null, "BLOCKED", 1, id)
            verify(base.copy(last = base.last.copy(nodes = nodes)), "RESULTS", null, "BLOCKED", 2, id)
        }
    }

    @Test fun expandedVocabularyStillRejectsConflicts() {
        val title = Node(ID + "search_results_title", text = "「猫」の検索結果")
        val empty = Node(ID + "search_empty_state", text = "No results matching 猫")
        verify(stable(listOf(title.copy(description = "?"))), "RESULTS", null, "UNKNOWN", 1, "unknown")
        verify(stable(listOf(title, empty)), "UNCONFIRMED", null, "MIXED", 1, "mixed")
        verify(stable(listOf(empty.copy(text = title.text))), "RESULTS", null, "KIND", 1, "kind")
        verify(stable(listOf(title, Node(ID + "login_button", visible = false))),
            "RESULTS", "RESULTS", "OK", 2, "hidden control")
    }
}
