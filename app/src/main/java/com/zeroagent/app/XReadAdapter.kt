package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node

private const val MAX_NODES = 1024
private const val MAX_BYTES = 1024 * 1024
private const val QUERY_BYTES = 4096

// Debit before allocation. Reject malformed UTF-16 instead of counting replacement bytes.
private fun String.remainingBytes(limit: Int): Int {
    if (length > limit) return -1
    var left = limit
    var i = 0
    while (i < length) {
        val c = this[i++]
        left -= when {
            c.code < 128 -> 1
            c.code < 2048 -> 2
            c.isHighSurrogate() && i < length && this[i].isLowSurrogate() -> { i++; 4 }
            c.isSurrogate() -> return -1
            else -> 3
        }
        if (left < 0) return -1
    }
    return left
}

/** One owner-issued request in one live session. No reconstruction from numeric IDs. */
internal class XReadAdapter(private val owner: Owner, private val source: Source) {
    class Field
    data class Scope(
        val job: Long, val generation: Long, val operation: Long, val request: Long,
        val window: Long, val version: Long, val epoch: Long, val field: Field,
        val query: String, val start: Long, val expires: Long
    ) {
        fun valid() = listOf(job, generation, operation, request, window, version, epoch).all { it > 0 } &&
            start >= 0 && expires > start && query.remainingBytes(QUERY_BYTES) >= 0 &&
            query.isNotBlank() && query == query.trim() &&
            query.none { it.isISOControl() }
    }

    data class Ticket(val scope: Scope)
    data class Capture(val ticket: Ticket, val field: Field)
    enum class Surface { CONTENT, AUTH, NOTIFICATION, UNKNOWN }
    data class Frame(
        val capture: Capture?, val scope: Scope, val field: Field?, val tick: Long,
        val pkg: String, val foreground: Boolean, val unlocked: Boolean, val surface: Surface,
        val completeSingleRoot: Boolean, val consent: Boolean, val live: Boolean, val nodes: List<Node>
    )
    enum class Meaning { RESULTS, EMPTY }
    data class Comparison(val legacy: XSearchEvidence.Destination, val blocked: Boolean, val strict: Meaning)
    fun interface Source { fun read(expected: Capture): Frame? }

    // Owner must revoke on any intervening change (including ABA), attest fresh reads
    // and sample the same monotonic clock. Missing evidence returns null.
    interface Owner {
        val grant: Grant
        fun current(ticket: Ticket): Long?
    }

    /** Shared across adapters. Revocation and final in-memory delivery serialize here. */
    class Grant(scope: Scope) {
        val ticket = Ticket(scope)
        val first = Capture(ticket, scope.field)
        val second = Capture(ticket, scope.field)
        private var used = false
        private var revoked = false

        @Synchronized fun revoke() { revoked = true }
        @Synchronized fun claim(candidate: Ticket): Boolean {
            if (used || revoked || candidate !== ticket) return false
            used = true
            return true
        }
        @Synchronized fun live() = !revoked && !Thread.currentThread().isInterrupted
        @Synchronized fun finish(candidate: Ticket): Boolean {
            if (candidate !== ticket || !used || !live()) return false
            revoked = true
            return true
        }
    }

    fun compare(ticket: Ticket, enabled: Boolean = false): Comparison? {
        if (!enabled) return null
        return try {
            val grant = owner.grant
            if (!grant.claim(ticket)) return null
            try {
                val value = inspect(grant) ?: return null
                if (grant.finish(ticket)) value else null
            } finally {
                grant.revoke()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun inspect(grant: Grant): Comparison? {
        val ticket = grant.ticket
        val scope = ticket.scope
        if (!scope.valid()) return null
        var last = scope.start
        fun advance(time: Long): Boolean {
            if (time < last || time >= scope.expires) return false
            last = time
            return true
        }
        // Recheck after callbacks. Atomic revocation on replacement remains an Owner duty.
        fun bound() = grant.live() && owner.grant === grant && grant.live()
        fun current() = bound() &&
            (owner.current(ticket)?.let { advance(it) } == true) && bound()

        fun read(expected: Capture): Pair<Long, List<Node>>? {
            if (!current()) return null
            val frame = source.read(expected) ?: return null
            if (!bound() || frame.capture !== expected || frame.scope != scope || frame.field !== scope.field ||
                frame.pkg != "com.twitter.android" || !frame.foreground || !frame.unlocked ||
                frame.surface != Surface.CONTENT || !frame.completeSingleRoot || !frame.live ||
                !frame.consent || !advance(frame.tick) || !grant.live()) return null
            val nodes = snapshot(frame.nodes, grant) ?: return null
            if (!bound()) return null
            return frame.tick to nodes
        }

        val (start, first) = read(grant.first) ?: return null
        val legacy = XSearchEvidence.destination(first, scope.query)
        val blocked = XSearchEvidence.isBlocked(first)
        val proof = classify(first, scope.query) ?: return null
        val (end, second) = read(grant.second) ?: return null
        if (!current() || end <= start || classify(second, scope.query) != proof ||
            XSearchEvidence.isBlocked(second) != blocked) return null
        val value = Comparison(legacy, blocked, proof.meaning)
        if (!current()) return null
        return value
    }

    // Only immutable Node values escape the source list. Never trust size or bulk toArray.
    private fun snapshot(nodes: List<Node>, grant: Grant): List<Node>? {
        val count = nodes.size
        if (count !in 1..MAX_NODES || !grant.live()) return null
        val copy = ArrayList<Node>(count)
        var remaining = MAX_BYTES
        val iterator = nodes.iterator()
        repeat(count) {
            if (!grant.live() || !iterator.hasNext() || !grant.live()) return null
            val node = iterator.next()
            if (!grant.live() || node.password) return null
            for (text in listOf(node.resourceId, node.hint, node.text, node.description)) {
                remaining = text.remainingBytes(remaining)
                if (remaining < 0) return null
            }
            copy.add(node)
        }
        if (!grant.live() || iterator.hasNext() || nodes.size != count) return null
        for (i in copy.indices) if (!grant.live() || nodes[i] != copy[i]) return null
        return copy.takeIf { nodes.size == count && grant.live() }
    }

    private data class Proof(val meaning: Meaning, val headings: Set<Pair<String, String>>)

    private val prefix = "com.twitter.android:id/"
    private val forbidden = setOf("tweet_compose", "tweet_composer", "tweet_content", "dm_composer",
        "message_input", "login_password", "password", "login_button", "signup_button", "sign_in_button")

    // Exact templates only. Preserve case and internal spaces. Reject ambiguous quoted queries.
    private fun classify(nodes: List<Node>, q: String): Proof? {
        if (q.first() in "\"“「" || q.last() in "\"”」") return null
        val forms = listOf(q, "\"$q\"", "“$q”", "「$q」")
        val results = forms.flatMap { listOf("Search results for $it", "Search results matching $it",
            "検索結果：$it", "検索結果: $it", "検索結果： $it", "検索結果:$it") } + "「$q」の検索結果"
        val empty = forms.flatMap { listOf("No results for $it", "No results matching $it") } +
            listOf("「$q」の検索結果はありません", "「$q」の検索結果はありません。")
        val headings = mutableSetOf<Pair<String, String>>()
        var answer: Meaning? = null
        for (node in nodes.filter { it.visible }) {
            if (node.password || node.editable && node.focused) return null
            if (!node.resourceId.startsWith(prefix)) continue
            val kind = when (node.resourceId.removePrefix(prefix)) {
                in forbidden -> return null
                "search_results_header", "search_results_title", "search_results_query" -> Meaning.RESULTS
                "search_results_empty", "search_empty_state" -> Meaning.EMPTY
                else -> continue
            }
            if (node.editable || answer != null && answer != kind) return null
            val allowed = if (kind == Meaning.RESULTS) results else empty
            val labels = listOf(node.text, node.description).filter { it.isNotEmpty() }
            if (labels.isEmpty() || labels.any { it !in allowed }) return null
            for (label in labels) headings.add(node.resourceId to label)
            answer = kind
        }
        return Proof(answer ?: return null, headings)
    }
}
