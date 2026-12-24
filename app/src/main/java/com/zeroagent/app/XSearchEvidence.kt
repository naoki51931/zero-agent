package com.zeroagent.app

import java.util.Locale

/** Read-only X search proof; labels in posts cannot authorize a control or results surface. */
internal object XSearchEvidence {
    enum class Destination { UNCONFIRMED, RESULTS, EMPTY }
    data class Node(
        val resourceId: String = "", val hint: String = "", val text: String = "", val description: String = "",
        val visible: Boolean = true, val editable: Boolean = false, val focused: Boolean = false,
        val clickable: Boolean = false, val password: Boolean = false,
        val fromX: Boolean = true, val imeEnter: Boolean = false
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
    private val found = listOf(
        Regex("^search results (?:for|matching) (.+)$", RegexOption.IGNORE_CASE),
        Regex("^検索結果\\s*[:：]\\s*(.+)$"),
        Regex("^「(.+)」の検索結果$")
    )
    private val empty = listOf(
        Regex("^no results (?:for|matching) (.+)$", RegexOption.IGNORE_CASE),
        Regex("^「(.+)」の検索結果はありません[。]?$")
    )

    private fun normalized(value: String): String = value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    private fun id(node: Node): String = node.resourceId.takeIf { it.startsWith(prefix) }?.removePrefix(prefix).orEmpty()
    // A label-free result or login marker must survive the service's text filter.
    fun isSearchGuardId(resourceId: String?): Boolean {
        if (resourceId == null || !resourceId.startsWith(prefix)) return false
        val name = resourceId.removePrefix(prefix)
        return name in resultIds || name in blockedIds
    }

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
                (id(node) in fieldIds || normalized(node.hint) in searchHints || node.focused)
        }?.takeIf { nodes[it].fromX && id(nodes[it]) in fieldIds }
    }

    fun searchEntry(nodes: List<Node>): Int? {
        if (isBlocked(nodes)) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.clickable && !node.editable && node.fromX && id(node) in entryIds &&
                labels(node).any { normalized(it) in entryLabels }
        }
    }

    fun confirmedInput(nodes: List<Node>, query: String): Int? =
        searchField(nodes)?.takeIf { query.isNotBlank() && normalized(nodes[it].text) == normalized(query) }

    fun submitButton(nodes: List<Node>, query: String): Int? {
        if (confirmedInput(nodes, query) == null) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.clickable && !node.editable && node.fromX &&
                id(node) in submitIds && labels(node).any { normalized(it) in submitLabels }
        }
    }

    private fun submitCandidate(node: Node) =
        node.visible && node.clickable && !node.editable && id(node) !in entryIds &&
            (id(node) in submitIds || labels(node).any { normalized(it) in submitLabels })

    private fun parseMarker(label: String): Pair<Destination, String>? =
        found.firstNotNullOfOrNull { it.matchEntire(label.trim())?.groupValues?.get(1) }
            ?.let { Destination.RESULTS to quotedQuery(it) }
            ?: empty.firstNotNullOfOrNull { it.matchEntire(label.trim())?.groupValues?.get(1) }
                ?.let { Destination.EMPTY to quotedQuery(it) }

    private fun looksLikeResult(node: Node) = node.visible && !node.editable &&
        (id(node) in resultIds || labels(node).any { parseMarker(it) != null })

    enum class Submit { IME, BUTTON }

    fun submitOnce(
        nodes: List<Node>, query: String, api: Int, activeInX: () -> Boolean,
        perform: (Int, Submit) -> Boolean?
    ): Boolean {
        val field = confirmedInput(nodes, query) ?: return false
        if (nodes.any(::looksLikeResult)) return false
        val button = submitButton(nodes, query)
        // No button is valid for IME. A conflicting control is not evidence of absence.
        if (button == null && nodes.any(::submitCandidate)) return false
        val ime = api >= 30 && nodes[field].focused && nodes[field].imeEnter
        val target = if (ime) field else button ?: return false
        if (!activeInX()) return false
        return perform(target, if (ime) Submit.IME else Submit.BUTTON) == true
    }

    fun destination(nodes: List<Node>, query: String): Destination {
        if (query.isBlank() || isBlocked(nodes) || nodes.any { it.visible && it.editable && it.focused })
            return Destination.UNCONFIRMED
        val markers = nodes.filter(::looksLikeResult).flatMap {
            if (!it.fromX || id(it) !in resultIds) return Destination.UNCONFIRMED
            labels(it).ifEmpty { return Destination.UNCONFIRMED }
        }
        val matches = markers.map { parseMarker(it) ?: return Destination.UNCONFIRMED }.distinct()
        if (matches.size != 1 || matches.single().second != normalized(query)) return Destination.UNCONFIRMED
        return matches.single().first
    }
}
