package com.zeroagent.app

/** Main-thread only. Each analysis (including the next step of one run) owns its cleanup. */
internal class AnalysisOwner {
    private var current: Any? = null
    var pending = false
        private set

    fun invalidate() {
        current = null
        pending = false
    }

    fun begin(): Any {
        check(!pending)
        pending = true
        return Any().also { current = it }
    }

    fun owns(ticket: Any) = current === ticket

    fun finish(ticket: Any) {
        if (owns(ticket)) invalidate()
    }

    // Manual feedback can be superseded without blocking the next analysis.
    fun observe(): Any {
        check(!pending)
        return Any().also { current = it }
    }
}
