package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node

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

fun main() {
    val fixtures = cases()
    val ids = expected.map { it.substringBefore(' ') }
    check(ids.size == 48 && ids.toSet() == fixtures.keys && fixtures.size == ids.size)
    val baseline = fixtures.mapValues { it.value.snapshot() }
    repeat(100) {
        for (order in listOf(expected, expected.reversed())) for (row in order) {
            val id = row.substringBefore(' ')
            val source = fixtures.getValue(id)
            val old = source.snapshot()
            val fresh = source.snapshot()
            val legacy = XSearchEvidence.destination(old.first.nodes, old.first.query).name
            val outcome = shadow(fresh)
            val actual = listOf(id, legacy, outcome.published ?: "-", outcome.reason,
                outcome.reads.toString()).joinToString(" ")
            check(actual == row) { actual }
            check(source == baseline.getValue(id) && old == source && fresh == source) { id }
        }
    }
}
