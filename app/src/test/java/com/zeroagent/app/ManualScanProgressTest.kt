package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import com.zeroagent.app.ManualScanProgress.Phase

class ManualScanProgressTest {
    @Test fun waitingAndRunningRejectDuplicatesUntilCancellationUnwinds() = runBlocking {
        for (started in listOf(false, true)) {
            val progress = ManualScanProgress()
            val events = mutableListOf<Pair<Phase, String?>>()
            progress.observe { phase, status -> events.add(phase to status) }
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                progress.run { start ->
                    if (started) start()
                    awaitCancellation()
                }
            }
            assertEquals(if (started) Phase.SCANNING else Phase.WAITING, events.last().first)
            progress.run { throw AssertionError("duplicate") }
            job.cancelAndJoin()
            assertEquals(Phase.IDLE to null, events.last())
            progress.run { start -> start(); error("private") }
            assertEquals(Phase.IDLE to "error", events.last())
            progress.run { start -> start(); "image_saved" }
            assertEquals(Phase.IDLE to "image_saved", events.last())
        }
    }
}
