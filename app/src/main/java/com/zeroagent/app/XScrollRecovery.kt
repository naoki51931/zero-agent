package com.zeroagent.app

/** One page boundary. Observations never capture, persist, submit or scroll again. */
internal object XScrollRecovery {
    data class Frame(val window: Int, val nodes: List<XSearchEvidence.Node>, val ids: Set<String>)
    enum class Outcome { READY, UNCOMPARABLE, UNAVAILABLE, CHANGED_SURFACE, CANCELLED, NO_PROGRESS }

    suspend fun advance(
        query: String, window: Int, active: () -> Boolean,
        observe: () -> Frame?, scroll: () -> Boolean, pause: suspend (Long) -> Unit
    ): Outcome {
        fun verified() = observe()?.takeIf {
            window >= 0 && it.window == window &&
                XSearchEvidence.destination(it.nodes, query) == XSearchEvidence.Destination.RESULTS
        }
        if (!active()) return Outcome.CANCELLED
        val before = verified() ?: return Outcome.CHANGED_SURFACE
        if (!active()) return Outcome.CANCELLED
        if (!scroll()) return Outcome.UNAVAILABLE
        var sawVerifiedCard = false
        repeat(3) { attempt ->
            if (!active()) return Outcome.CANCELLED
            pause(if (attempt == 0) 1600L else XResultRecovery.INTERVAL_MS)
            if (!active()) return Outcome.CANCELLED
            val after = verified() ?: return Outcome.CHANGED_SURFACE
            if (!active()) return Outcome.CANCELLED
            // No verified baseline on image-only surfaces: preserve the existing capture path.
            if (before.ids.isEmpty()) return Outcome.UNCOMPARABLE
            if (after.ids.isNotEmpty()) sawVerifiedCard = true
            if (after.ids.any { it !in before.ids }) return Outcome.READY
        }
        return if (sawVerifiedCard) Outcome.NO_PROGRESS else Outcome.UNCOMPARABLE
    }
}
