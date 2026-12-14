package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node

/** One instance per query in a user-started X research run. No retry after dispatch. */
internal class XSearchConfirmation(private val query: String) {
    data class Window(val owner: String?, val id: Int)
    data class Screen<T>(
        val window: Window, val event: Window?, val nodes: List<Node>,
        val identities: List<T>, val enabled: List<Boolean>
    )
    private data class Target<T>(val window: Window, val field: T, val button: T, val fieldId: String, val buttonId: String)
    enum class Outcome { STOPPED, ACCEPTED, UNKNOWN }

    private var consumed = false

    private fun <T> target(screen: Screen<T>, input: T): Target<T>? {
        val window = screen.window
        if (window.owner != "com.twitter.android" || window.id < 0 || screen.event != window) return null
        val nodes = screen.nodes
        if (nodes.any { it.visible && (it.resourceId in forbidden || restriction.containsMatchIn(it.description) ||
                (!it.editable && restriction.containsMatchIn(it.text))) }) return null
        val field = XSearchEvidence.focusedField(nodes) ?: return null
        if (nodes.indices.singleOrNull { nodes[it].visible && nodes[it].editable } != field ||
            nodes.indices.singleOrNull { nodes[it].visible && nodes[it].focused } != field ||
            !screen.enabled[field] || nodes[field].text != query || nodes[field].resourceId.isBlank() ||
            screen.identities[field] != input) return null
        val button = XSearchEvidence.submitButton(nodes, query) ?: return null
        if (!nodes[button].enabled || !screen.enabled[button] || screen.identities[button] == input) return null
        return Target(window, input, screen.identities[button], nodes[field].resourceId, nodes[button].resourceId)
    }

    /** A null result means no input was accepted. Always release the retained editor. */
    suspend fun <T : Any> fillAndSubmit(
        active: () -> Boolean, fill: () -> T?, afterInput: suspend () -> Unit,
        release: (T) -> Unit, observe: () -> Screen<T>?, click: (T) -> Boolean
    ): Outcome? {
        if (consumed || !active()) return Outcome.STOPPED
        val input = fill() ?: return null
        return try {
            if (!active()) return Outcome.STOPPED
            afterInput()
            submit(input, active, observe, click)
        } finally {
            release(input)
        }
    }

    fun <T> submit(input: T, active: () -> Boolean, observe: () -> Screen<T>?, click: (T) -> Boolean): Outcome {
        if (consumed || !active()) return Outcome.STOPPED
        consumed = true
        val first = observe()?.let { target(it, input) } ?: return Outcome.STOPPED
        if (!active()) return Outcome.STOPPED
        val current = observe()?.let { target(it, input) } ?: return Outcome.STOPPED
        if (current != first || !active()) return Outcome.STOPPED
        return try {
            if (click(current.button)) Outcome.ACCEPTED else Outcome.UNKNOWN
        } catch (_: IllegalStateException) {
            Outcome.UNKNOWN
        }
    }

    private companion object {
        val forbidden = setOf("search_results_header", "search_results_title", "search_results_query",
            "search_results_empty", "search_empty_state", "captcha", "challenge", "access_denied",
            "rate_limit", "account_locked").map { "com.twitter.android:id/$it" }.toSet()
        val restriction = Regex("captcha|access denied|rate limit|verify your identity|sign in|log in|ログイン|認証|アクセス制限|利用制限|回数制限", RegexOption.IGNORE_CASE)
    }
}
