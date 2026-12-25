package com.zeroagent.app

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Shared across Activity recreation. Clicks and dialog responses run on the UI thread. */
internal class DraftSelection {
    private val running = AtomicBoolean()
    private var generation = 0L

    fun callback(
        scope: CoroutineScope,
        ready: () -> Boolean,
        confirmNew: (start: () -> Unit) -> Unit,
        select: suspend () -> Unit
    ): () -> Unit {
        fun start(expected: Long) {
            if (expected != generation || !scope.isActive || running.get() || !ready()) return
            if (!running.compareAndSet(false, true)) return
            generation++
            // Also releases a launch cancelled before entering its body.
            scope.launch { select() }.invokeOnCompletion { running.set(false) }
        }
        return {
            if (scope.isActive && !running.get()) {
                val expected = generation
                if (expected == 0L) start(expected)
                else confirmNew { start(expected) }
            }
        }
    }
}
