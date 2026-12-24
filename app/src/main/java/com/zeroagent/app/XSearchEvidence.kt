package com.zeroagent.app

import java.util.Locale

/** Read-only X search proof; labels in posts cannot authorize a control or results surface. */
internal object XSearchEvidence {
    enum class Destination { UNCONFIRMED, RESULTS, EMPTY }
    data class Node(
        val resourceId: String = "", val hint: String = "", val text: String = "", val description: String = "",
        val visible: Boolean = true, val editable: Boolean = false, val focused: Boolean = false,
        val clickable: Boolean = false, val password: Boolean = false
    )

    private const val prefix = "com.twitter.android:id/"
    private val fieldIds = setOf("search_src_text", "search_query", "search_query_input", "search_edit_text", "search_input")
    private val searchHints = setOf("search x", "search twitter", "search posts", "xを検索", "twitterを検索", "ポストを検索")
    private val entryIds = setOf("search", "search_box", "search_bar", "search_icon", "explore", "explore_tab", "navigation_search")
    private val entryLabels = searchHints + setOf("search", "explore", "検索", "話題を検索")
    private val submitIds = setOf("search_submit", "search_button", "search_action", "search_go_btn")
    private val submitLabels = setOf("search", "search posts", "検索", "検索する", "ポストを検索")
    private val resultIds = setOf("search_results_header", "search_results_title", "search_results_query", "search_results_empty", "search_empty_state")
    private val blockedIds = setOf("tweet_compose", "tweet_composer", "tweet_content", "dm_composer", "message_input",
        "login_password", "password", "login_button", "signup_button", "sign_in_button")
    // Only UI separators may vary. Never fold these spaces inside a query.
    private const val gap = "[ \u00a0\u3000]+"
    private val found = listOf(
        Regex("^search${gap}results${gap}(?:for|matching)${gap}(.+)$", RegexOption.IGNORE_CASE),
        Regex("^検索結果[\\s\u00a0\u3000]*[:：][\\s\u00a0\u3000]*(.+)$"),
        Regex("^「(.+)」の検索結果$")
    )
    private val empty = listOf(
        Regex("^no${gap}results${gap}(?:for|matching)${gap}(.+)$", RegexOption.IGNORE_CASE),
        Regex("^「(.+)」の検索結果はありません[。]?$")
    )

    private fun normalized(value: String): String = value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    private fun controlLabel(value: String) = normalized(value.replace('\u00a0', ' ').replace('\u3000', ' '))
    private fun id(node: Node): String = node.resourceId.takeIf { it.startsWith(prefix) }?.removePrefix(prefix).orEmpty()
    private fun quotedQuery(value: String): String {
        val s = value.trim()
        return normalized(when {
            s.length >= 2 && ((s.first() == '"' && s.last() == '"') ||
                (s.first() == '“' && s.last() == '”') || (s.first() == '「' && s.last() == '」')) ->
                s.substring(1, s.lastIndex)
            else -> s
        })
    }
    private fun labels(node: Node): List<String> = listOf(node.text, node.description).filter { it.isNotBlank() }
    fun isBlocked(nodes: List<Node>): Boolean = nodes.any { it.visible && (it.password || id(it) in blockedIds) }

    fun searchField(nodes: List<Node>): Int? {
        if (isBlocked(nodes)) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.editable && !node.password &&
                (id(node) in fieldIds || (node.resourceId.isBlank() && controlLabel(node.hint) in searchHints))
        }
    }

    fun searchEntry(nodes: List<Node>): Int? {
        if (isBlocked(nodes)) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.clickable && !node.editable && id(node) in entryIds &&
                labels(node).any { controlLabel(it) in entryLabels }
        }
    }

    fun confirmedInput(nodes: List<Node>, query: String): Int? =
        searchField(nodes)?.takeIf { query.isNotBlank() && normalized(nodes[it].text) == normalized(query) }

    fun submitButton(nodes: List<Node>, query: String): Int? {
        if (confirmedInput(nodes, query) == null) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.clickable && !node.editable && id(node) in submitIds &&
                labels(node).any { controlLabel(it) in submitLabels }
        }
    }

    private fun resultMarker(node: Node) = node.visible && !node.editable && id(node) in resultIds

    // An unparseable result surface must not become permission to submit.
    fun submit(
        nodes: List<Node>, query: String, supportsEnter: (Int) -> Boolean,
        enter: (Int) -> Boolean, click: (Int) -> Boolean
    ): Boolean {
        if (nodes.any(::resultMarker)) return false
        val index = confirmedInput(nodes, query) ?: return false
        if (nodes[index].focused && supportsEnter(index)) return enter(index)
        return submitButton(nodes, query)?.let(click) ?: false
    }

    fun destination(nodes: List<Node>, query: String): Destination {
        if (query.isBlank() || isBlocked(nodes) || searchField(nodes)?.let { nodes[it].focused } == true)
            return Destination.UNCONFIRMED
        val markers = nodes.filter(::resultMarker).flatMap {
            labels(it).ifEmpty { return Destination.UNCONFIRMED }
        }
        val matches = markers.map { label ->
            found.firstNotNullOfOrNull { it.matchEntire(label.trim())?.groupValues?.get(1) }
                ?.let { Destination.RESULTS to quotedQuery(it) }
                ?: empty.firstNotNullOfOrNull { it.matchEntire(label.trim())?.groupValues?.get(1) }
                    ?.let { Destination.EMPTY to quotedQuery(it) }
                ?: return Destination.UNCONFIRMED
        }.distinct()
        if (matches.size != 1 || matches.single().second != normalized(query)) return Destination.UNCONFIRMED
        return matches.single().first
    }

    fun observation(nodes: List<Node>, query: String): XResultRecovery.Signal =
        if (isBlocked(nodes)) XResultRecovery.Signal.BLOCKED
        else when (destination(nodes, query)) {
            Destination.RESULTS -> XResultRecovery.Signal.RESULTS
            Destination.EMPTY -> XResultRecovery.Signal.EMPTY
            Destination.UNCONFIRMED -> XResultRecovery.Signal.PENDING
        }
}
