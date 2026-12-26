package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node

/** One owner-issued request in one live session. No reconstruction from numeric IDs. */
internal class XReadAdapter(private val owner: Owner, private val source: Source) {
    class Field
    data class Scope(
        val job: Long, val generation: Long, val operation: Long, val request: Long,
        val window: Long, val version: Long, val epoch: Long, val field: Field,
        val query: String, val start: Long, val expires: Long
    ) {
        fun valid() = listOf(job, generation, operation, request, window, version, epoch).all { it > 0 } &&
            start >= 0 && expires > start && query.isNotBlank() && query == query.trim() &&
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
        @Synchronized private fun claim(candidate: Ticket): Boolean {
            if (used || revoked || candidate !== ticket) return false
            used = true
            return true
        }
        @Synchronized fun live() = !revoked && !Thread.currentThread().isInterrupted
        fun consume(candidate: Ticket, adapter: XReadAdapter): Comparison? {
            if (!claim(candidate)) return null
            return try {
                val value = adapter.inspect(this) ?: return null
                finish(value)
            } finally {
                revoke()
            }
        }

        @Synchronized private fun finish(value: Comparison): Comparison? {
            if (!used || !live()) return null
            revoked = true
            return value
        }
    }

    fun compare(ticket: Ticket, enabled: Boolean = false): Comparison? {
        if (!enabled) return null
        return try {
            owner.grant.consume(ticket, this)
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
        fun current() = grant.live() && owner.grant === grant &&
            (owner.current(ticket)?.let { advance(it) } == true) && grant.live()

        fun read(expected: Capture): Frame? {
            if (!current()) return null
            val frame = source.read(expected) ?: return null
            if (frame.capture !== expected || frame.scope != scope || frame.field !== scope.field ||
                frame.pkg != "com.twitter.android" || !frame.foreground || !frame.unlocked ||
                frame.surface != Surface.CONTENT || !frame.completeSingleRoot || !frame.live ||
                !frame.consent || !advance(frame.tick) || !grant.live()) return null
            return frame.copy(nodes = frame.nodes.toList())
        }

        val first = read(grant.first) ?: return null
        val legacy = XSearchEvidence.destination(first.nodes, scope.query)
        val blocked = XSearchEvidence.isBlocked(first.nodes)
        val meaning = classify(first.nodes, scope.query) ?: return null
        val second = read(grant.second) ?: return null
        if (!current() || second.tick <= first.tick || second.nodes != first.nodes ||
            classify(second.nodes, scope.query) != meaning) return null
        val value = Comparison(legacy, blocked, meaning)
        if (!current()) return null
        return value
    }

    private val prefix = "com.twitter.android:id/"
    private val forbidden = setOf("tweet_compose", "tweet_composer", "tweet_content", "dm_composer",
        "message_input", "login_password", "password", "login_button", "signup_button", "sign_in_button")

    // Exact templates only. Preserve case and internal spaces. Reject ambiguous quoted queries.
    private fun classify(nodes: List<Node>, q: String): Meaning? {
        if (q.first() in "\"“「" || q.last() in "\"”」") return null
        val forms = listOf(q, "\"$q\"", "“$q”", "「$q」")
        val results = forms.flatMap { listOf("Search results for $it", "Search results matching $it",
            "検索結果：$it", "検索結果: $it", "検索結果： $it", "検索結果:$it") } + "「$q」の検索結果"
        val empty = forms.flatMap { listOf("No results for $it", "No results matching $it") } +
            listOf("「$q」の検索結果はありません", "「$q」の検索結果はありません。")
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
            answer = kind
        }
        return answer
    }
}
