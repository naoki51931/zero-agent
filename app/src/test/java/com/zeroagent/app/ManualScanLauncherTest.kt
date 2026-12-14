package com.zeroagent.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class ManualScanLauncherTest {
    @Test fun burstBeforeDispatchAndDuringScanDoesNotQueueAnotherScan() = runBlocking {
        val manual = ManualScanLauncher()
        val importer = Mutex()
        val finish = CompletableDeferred<Unit>()
        var starts = 0
        var scans = 0
        val click = {
            manual.start(this) {
                starts++
                importer.withLock {
                    scans++
                    finish.await()
                }
            }
        }
        click()
        click()
        yield()
        click()
        yield()
        val pending = starts
        finish.complete(Unit)
        yield()
        yield()
        assertEquals(1, pending)
        assertEquals(1, scans)
        click()
        yield()
        assertEquals(2, scans)
    }

    @Test fun cancellationBeforeDispatchAndWhileSuspendedReleasesEntry() = runBlocking {
        val manual = ManualScanLauncher()
        val first = CoroutineScope(coroutineContext + SupervisorJob())
        var starts = 0
        manual.start(first) { starts++ }
        first.cancel()
        yield()
        val second = CoroutineScope(coroutineContext + SupervisorJob())
        manual.start(second) {
            starts++
            CompletableDeferred<Unit>().await()
        }
        yield()
        assertEquals(1, starts)
        second.cancel()
        yield()
        manual.start(this) { starts++ }
        yield()
        assertEquals(2, starts)
    }

    @Test fun failureReleasesEntryAndIndependentActionCanRun() = runBlocking {
        var errors = 0
        val scope = CoroutineScope(coroutineContext + SupervisorJob() +
            CoroutineExceptionHandler { _, _ -> errors++ })
        val manual = ManualScanLauncher()
        var runs = 0
        manual.start(scope) { error("fake scan") }
        ManualScanLauncher().start(this) { runs++ }
        yield()
        assertEquals(1, errors)
        assertEquals(1, runs)
        manual.start(this) { runs++ }
        yield()
        assertEquals(2, runs)
        scope.cancel()
    }
}
