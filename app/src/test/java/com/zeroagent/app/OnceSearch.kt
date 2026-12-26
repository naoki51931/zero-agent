package com.zeroagent.app

// Test-only contract. Serialized UI events, no persistence. The trusted host must
// rotate epochs on every change (including change-back), stop and panel disposal.
// Search purpose and field ownership cannot be inferred from a model or a label.
internal data class SearchContext(
    val request: Long, val observation: Long, val revision: Long,
    val app: String, val field: String, val searchConfirmed: Boolean
)

internal data class SearchDisplay(
    val context: SearchContext, val kind: String, val selector: String,
    val label: String, val value: String
)

internal class OnceSearch(private val start: SearchContext, private val manual: Boolean) {
    private data class Grant(val context: SearchContext, val exact: String)
    private var grant: Grant? = null
    private var displayed: SearchDisplay? = null
    private var approved = false
    private var closed = false

    fun cancel() {
        closed = true
        grant = null
        displayed = null
        approved = false
    }

    private fun reject(): Boolean {
        cancel()
        return false
    }

    // Independent blank search form, before suggestion. Only its explicit
    // confirmation callback may call this. No text derived from the proposal.
    fun confirmSearch(now: SearchContext, typed: String, nonSensitive: Boolean): Boolean {
        if (closed || grant != null || displayed != null || now != start ||
            !now.searchConfirmed || now.app.isBlank() || now.field.isBlank() ||
            !nonSensitive || typed.isBlank() || typed.length > 300) return reject()
        grant = Grant(now, typed)
        return true
    }

    fun publish(snapshot: SearchDisplay): Boolean {
        if (closed || displayed != null || snapshot.context != start ||
            snapshot.label.isBlank() || snapshot.selector.isBlank()) return reject()
        when (snapshot.kind) {
            "fill" -> if (grant != Grant(start, snapshot.value)) return reject()
            "click" -> grant = null
            else -> return reject()
        }
        displayed = snapshot
        return true
    }

    // The button retains the actual immutable snapshot, not a mutable slot.
    fun press(button: SearchDisplay, now: SearchContext): Boolean {
        if (closed || !manual || approved || button !== displayed || now != start) return reject()
        approved = true
        return true
    }

    fun consume(current: SearchDisplay, automatic: Boolean, safe: Boolean): Boolean {
        val allowed = !closed && safe && automatic != manual && approved == manual &&
            current == displayed && (current.kind == "click" || grant == Grant(start, current.value))
        cancel()
        return allowed
    }
}
