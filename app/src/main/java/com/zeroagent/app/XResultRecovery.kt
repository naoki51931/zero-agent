package com.zeroagent.app

/** Bounded post-submit observer. Only observes UI; never submits or performs any external action. */
internal object XResultRecovery {
    const val MAX_OBSERVATIONS = 8
    const val INTERVAL_MS = 750L

    enum class Signal { RESULTS, EMPTY, PENDING, BLOCKED, WRONG_WINDOW }
    enum class Outcome { RESULTS, EMPTY, TIMED_OUT, BLOCKED, WRONG_WINDOW, CANCELLED }

    suspend fun observe(
        isActive: () -> Boolean,
        pause: suspend (Long) -> Unit,
        signal: () -> Signal
    ): Outcome {
        repeat(MAX_OBSERVATIONS) {
            if (!isActive()) return Outcome.CANCELLED
            pause(INTERVAL_MS)
            if (!isActive()) return Outcome.CANCELLED
            val observed = signal()
            if (!isActive()) return Outcome.CANCELLED
            when (observed) {
                Signal.RESULTS -> return Outcome.RESULTS
                Signal.EMPTY -> return Outcome.EMPTY
                Signal.BLOCKED -> return Outcome.BLOCKED
                Signal.WRONG_WINDOW -> return Outcome.WRONG_WINDOW
                Signal.PENDING -> Unit
            }
        }
        return Outcome.TIMED_OUT
    }
}
