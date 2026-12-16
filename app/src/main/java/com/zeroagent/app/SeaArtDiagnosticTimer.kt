package com.zeroagent.app

/** Main-thread only. A late render must not reactivate a paused screen. */
internal class SeaArtDiagnosticTimer(
    private val draw: () -> SeaArtDiagnostic,
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit
) {
    private var resumed = false
    private var pending: Runnable? = null

    fun resume() {
        resumed = true
        refresh()
    }

    fun stop() {
        resumed = false
        cancelPending()
    }

    private fun cancelPending() {
        pending?.let(remove)
        pending = null
    }

    fun refresh() {
        if (!resumed) return
        cancelPending()
        val delay = draw().refreshAfterMillis ?: return
        val callback = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                refresh()
            }
        }
        pending = callback
        post(callback, delay)
    }
}
