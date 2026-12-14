package com.zeroagent.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread owner. A cancelled predecessor cannot clear its successor's busy state. */
internal class BrowserRequest {
    private var job: Job? = null
    val running get() = job?.isActive == true

    fun stop() {
        job?.cancel()
    }

    fun launch(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit) {
        stop()
        val next = scope.launch(start = CoroutineStart.LAZY, block = block)
        job = next
        next.start()
    }
}
