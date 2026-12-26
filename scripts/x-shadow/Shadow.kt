package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node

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

internal fun shadow(input: Input): Outcome {
    var reads = 0
    fun reject(reason: String) = Outcome(null, reason, reads)
    var previous: ReadFrame? = null
    var headers = emptySet<Pair<String, String>>()
    var result: String? = null
    while (true) {
        val gate = input.gates[reads]
        if (gate != Interrupt.NONE) return reject(gate.name)
        if (reads == 2) return Outcome(result, "OK", reads)
        val f = if (reads++ == 0) input.first else input.last
        invalid(f, input.field, previous)?.let { return reject(it) }

        val visible = f.nodes.filter { it.visible }
        if (visible.any { it.password }) return reject("PASSWORD")
        if (visible.any { it.resourceId in blocked }) return reject("BLOCKED")
        if (visible.any { it.editable && it.focused }) return reject("FOCUS")
        val markers = visible.filter {
            !it.editable && (it.resourceId in resultIds || it.resourceId in emptyIds)
        }
        if (markers.isEmpty()) return reject("ABSENT")
        val current = markers.flatMap { node ->
            listOf(node.text, node.description).filter { it.isNotBlank() }
                .ifEmpty { listOf("") }.map { node.resourceId to it }
        }.toSet()
        val kinds = current.map { meaning(it.second) }.toSet()
        if ("UNKNOWN" in kinds) return reject("UNKNOWN")
        if (kinds.size != 1) return reject("MIXED")
        if ("OTHER" in kinds) return reject("OTHER")
        if (current.any { (id, label) -> (id in resultIds) != (meaning(label) == "RESULTS") })
            return reject("KIND")
        if (previous != null && current != headers) return reject("CHANGED")
        headers = current
        result = kinds.single()
        previous = f
    }
}
