package com.zeroagent.app

/** Main-thread only. Settings and persisted workflow state are not a live connection. */
internal class AssistConnection {
    private var release: (() -> Unit)? = null
    private var current: Any? = null
    var seaArtStarted = false
        private set

    fun startSeaArt() { seaArtStarted = true }

    fun connect(cleanup: () -> Unit): Any {
        current?.let { disconnect(it) }
        release = cleanup
        return Any().also { current = it }
    }

    fun owns(ticket: Any?) = ticket != null && current === ticket

    fun disconnect(ticket: Any?) {
        if (!owns(ticket)) return
        current = null
        seaArtStarted = false
        val cleanup = release
        release = null
        cleanup?.invoke()
    }

    fun stop(ticket: Any?) {
        if (owns(ticket)) seaArtStarted = false
    }
}

internal val assistConnection = AssistConnection()
