package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Signal
import com.zeroagent.app.XSearchConfirmation.Window
import com.zeroagent.app.XSearchEvidence.Destination
import com.zeroagent.app.XSearchEvidence.Node

/** Created only by an accepted click. A broken observation chain cannot be resumed. */
internal class XResultSession(val query: String, val window: Window, private val active: () -> Boolean) {
    private var stopped: Signal? = null
    private var updated = false
    private var candidate: Destination? = null

    fun event(source: Window) {
        if (source != window) stopped = Signal.WRONG_WINDOW
        else updated = true
    }

    fun stop(reason: Signal = Signal.BLOCKED): Signal {
        if (stopped == null) stopped = reason
        return requireNotNull(stopped)
    }

    fun observe(request: String, nodes: List<Node>?): Signal {
        stopped?.let { return it }
        if (!active() || request != query || nodes == null || XSearchEvidence.blockedResult(nodes)) return stop()
        if (nodes.any { it.visible && it.progressBar }) {
            if (candidate != null || XSearchEvidence.hasMarker(nodes)) return stop()
            return Signal.LOADING
        }
        val proof = XSearchEvidence.destination(nodes, query)
        if (proof == Destination.UNCONFIRMED) {
            if (candidate != null || XSearchEvidence.hasMarker(nodes)) return stop()
            return Signal.PENDING
        }
        // A result already present before the first post-click event is ambiguous.
        if (!updated) return stop()
        if (candidate == null) {
            candidate = proof
            return Signal.PENDING
        }
        if (proof != candidate) return stop()
        return if (proof == Destination.EMPTY) Signal.EMPTY else Signal.RESULTS
    }
}
