package com.zeroagent.app

/** Bounded post-submit observer. Only observes UI; never submits or performs any external action. */
internal object XResultRecovery {
    const val MAX_OBSERVATIONS = 8
    const val INTERVAL_MS = 750L

    const val TIMEOUT_MS = 10_000L

    enum class Signal { RESULTS, EMPTY, PENDING, LOADING, BLOCKED, WRONG_WINDOW }
    enum class Outcome { RESULTS, EMPTY, TIMED_OUT, BLOCKED, WRONG_WINDOW, CANCELLED }

    suspend fun observe(
        isActive: () -> Boolean,
        pause: suspend (Long) -> Unit,
        signal: () -> Signal,
        nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
    ): Outcome {
        val start = nowMs()
        fun remaining() = TIMEOUT_MS - (nowMs() - start)
        var interval = INTERVAL_MS
        repeat(MAX_OBSERVATIONS) {
            if (!isActive()) return Outcome.CANCELLED
            val budget = remaining()
            if (budget <= 0) return Outcome.TIMED_OUT
            pause(minOf(interval, budget))
            if (!isActive()) return Outcome.CANCELLED
            if (remaining() <= 0) return Outcome.TIMED_OUT
            val observed = signal()
            if (!isActive()) return Outcome.CANCELLED
            if (remaining() <= 0) return Outcome.TIMED_OUT
            when (observed) {
                Signal.RESULTS -> return Outcome.RESULTS
                Signal.EMPTY -> return Outcome.EMPTY
                Signal.BLOCKED -> return Outcome.BLOCKED
                Signal.WRONG_WINDOW -> return Outcome.WRONG_WINDOW
                Signal.LOADING -> interval = 2 * INTERVAL_MS
                Signal.PENDING -> interval = INTERVAL_MS
            }
        }
        return Outcome.TIMED_OUT
    }
}
