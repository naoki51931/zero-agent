package com.zeroagent.app

/** Bounded pre-submit navigation. No port can submit a search. */
internal object XSearchNavigation {
    enum class Screen { STOP, EDITABLE, PREVIOUS_RESULTS, OTHER_X }
    enum class Outcome { READY, CANCELLED, BLOCKED, EXHAUSTED }

    fun backIfInteractive(interactive: () -> Boolean?, back: () -> Boolean): Boolean {
        val allowed = try {
            interactive() == true
        } catch (_: RuntimeException) {
            false
        }
        return allowed && back()
    }

    suspend fun prepare(
        isActive: () -> Boolean,
        screen: () -> Screen,
        click: () -> Boolean,
        back: () -> Boolean,
        pause: suspend (Long) -> Unit
    ): Outcome {
        var clicks = 0
        var usedBack = false
        while (true) {
            if (!isActive()) return Outcome.CANCELLED
            val observed = screen()
            if (!isActive()) return Outcome.CANCELLED
            when (observed) {
                Screen.STOP -> return Outcome.BLOCKED
                Screen.EDITABLE -> return Outcome.READY
                else -> Unit
            }
            val waitMs = if (observed == Screen.PREVIOUS_RESULTS && clicks >= 2 && !usedBack) {
                usedBack = true
                if (!back()) return Outcome.EXHAUSTED
                1000L
            } else {
                if (clicks >= 3) return Outcome.EXHAUSTED
                clicks++
                click()
                850L
            }
            if (!isActive()) return Outcome.CANCELLED
            pause(waitMs)
            if (!isActive()) return Outcome.CANCELLED
        }
    }
}
