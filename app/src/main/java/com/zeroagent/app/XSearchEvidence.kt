package com.zeroagent.app

import java.util.Locale

/** Read-only X search proof; labels in posts cannot authorize a control or results surface. */
internal object XSearchEvidence {
    enum class Destination { UNCONFIRMED, RESULTS, EMPTY }
    data class Node(
        val resourceId: String = "", val hint: String = "", val text: String = "", val description: String = "",
        val visible: Boolean = true, val editable: Boolean = false, val focused: Boolean = false,
        val clickable: Boolean = false, val password: Boolean = false, val enabled: Boolean = true,
        val progressBar: Boolean = false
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
        Regex("^検索結果\\s*[:：] ?(.+)$"),
        Regex("^「(.+)」の検索結果$")
    )
    private val empty = listOf(
        Regex("^no results (?:for|matching) (.+)$", RegexOption.IGNORE_CASE),
        Regex("^「(.+)」の検索結果はありません[。]?$")
    )

    private fun normalized(value: String): String = value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    private fun id(node: Node): String = node.resourceId.takeIf { it.startsWith(prefix) }?.removePrefix(prefix).orEmpty()
    private fun quotedQuery(value: String): String {
        val s = value
        return when {
            s.length >= 2 && ((s.first() == '"' && s.last() == '"') ||
                (s.first() == '“' && s.last() == '”') || (s.first() == '「' && s.last() == '」')) ->
                s.substring(1, s.lastIndex)
            else -> s
        }
    }
    private fun labels(node: Node): List<String> = listOf(node.text, node.description).filter { it.isNotBlank() }
    fun isBlocked(nodes: List<Node>): Boolean = nodes.any { it.visible && (it.password || id(it) in blockedIds) }

    private fun isField(node: Node) = node.visible && node.editable && !node.password &&
        (id(node) in fieldIds || (node.resourceId.isBlank() && normalized(node.hint) in searchHints))

    fun searchField(nodes: List<Node>): Int? {
        if (isBlocked(nodes)) return null
        return nodes.indices.singleOrNull { isField(nodes[it]) }
    }

    fun inputScreen(nodes: List<Node>): XSearchNavigation.Screen {
        if (nodes.isEmpty() || isBlocked(nodes)) return XSearchNavigation.Screen.STOP
        if (nodes.none(::isField)) return XSearchNavigation.Screen.OTHER_X
        val index = searchField(nodes) ?: return XSearchNavigation.Screen.STOP
        return when {
            !nodes[index].enabled -> XSearchNavigation.Screen.STOP
            nodes[index].focused -> XSearchNavigation.Screen.EDITABLE
            else -> XSearchNavigation.Screen.WAIT_FOCUS
        }
    }

    fun focusedField(nodes: List<Node>): Int? =
        searchField(nodes)?.takeIf { nodes[it].enabled && nodes[it].focused }

    fun searchEntry(nodes: List<Node>): Int? {
        if (isBlocked(nodes)) return null
        return nodes.indices.singleOrNull { index ->
            val node = nodes[index]
            node.visible && node.clickable && !node.editable && id(node) in entryIds &&
                labels(node).any { normalized(it) in entryLabels }
        }
    }

    fun confirmedInput(nodes: List<Node>, query: String): Int? =
        searchField(nodes)?.takeIf { query.isNotBlank() && nodes[it].text == query }

    fun submitButton(nodes: List<Node>, query: String): Int? {
        if (confirmedInput(nodes, query) == null) return null
        val index = nodes.indices.singleOrNull { nodes[it].visible && id(nodes[it]) in submitIds } ?: return null
        val node = nodes[index]
        val names = labels(node)
        return index.takeIf {
            node.clickable && !node.editable && names.isNotEmpty() && names.all { normalized(it) in submitLabels }
        }
    }

    private val restrictions = setOf("captcha", "challenge", "access_denied", "rate_limit", "account_locked")
    private val restrictionText = Regex(
        "captcha|access denied|rate limit|verify your identity|sign in|log in|ログイン|認証|アクセス制限|利用制限|回数制限",
        RegexOption.IGNORE_CASE
    )

    fun blockedResult(nodes: List<Node>) = isBlocked(nodes) || nodes.any { node ->
        node.visible && (id(node) in restrictions || labels(node).any(restrictionText::containsMatchIn))
    }

    fun hasMarker(nodes: List<Node>) = nodes.any { it.visible && id(it) in resultIds }

    fun cleanInput(nodes: List<Node>, query: String): Int? {
        if (blockedResult(nodes) || hasMarker(nodes)) return null
        return confirmedInput(nodes, query)?.takeIf { index ->
            focusedField(nodes) == index && nodes.count { it.visible && it.editable } == 1
        }
    }

    fun destination(nodes: List<Node>, query: String): Destination {
        if (query.isBlank() || blockedResult(nodes) ||
            nodes.any { it.visible && (it.editable || id(it) in submitIds || id(it) in fieldIds) })
            return Destination.UNCONFIRMED
        // A raw query and a nearby list/title have no proven association with this submission.
        val marker = nodes.singleOrNull { it.visible && id(it) in resultIds } ?: return Destination.UNCONFIRMED
        val label = labels(marker).distinct().singleOrNull() ?: return Destination.UNCONFIRMED
        fun matches(patterns: List<Regex>) = patterns.any { pattern ->
            pattern.matchEntire(label)?.groupValues?.get(1)?.let { quotedQuery(it) == query } == true
        }
        return when {
            matches(empty) -> Destination.EMPTY
            id(marker) in setOf("search_results_empty", "search_empty_state") -> Destination.UNCONFIRMED
            matches(found) -> Destination.RESULTS
            else -> Destination.UNCONFIRMED
        }
    }
}
