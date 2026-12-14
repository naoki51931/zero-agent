package com.zeroagent.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** One per activity, shared by all renders of the manual import button. */
internal class ManualScanLauncher {
    private val running = AtomicBoolean()

    fun start(scope: CoroutineScope, scan: suspend () -> Unit) {
        if (!running.compareAndSet(false, true)) return
        val job = try {
            scope.launch { scan() }
        } catch (failure: Throwable) {
            running.set(false)
            throw failure
        }
        // Cancellation can happen before the coroutine body ever starts.
        job.invokeOnCompletion { running.set(false) }
    }
}
