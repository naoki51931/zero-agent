package com.zeroagent.app

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class ManualScanTest {
    private val mutex = Mutex()
    private val events = mutableListOf<Boolean>()
    private val progress = ManualScanProgress { events.add(it) }

    @Test fun returnsOriginalResultAndClearsBeforeNotification() = runBlocking {
        for (status in listOf("imported", "copy_failed", "not_found")) {
            events.clear()
            assertEquals(status, progress.scan(mutex) {
                assertEquals(listOf(true), events)
                status
            })
            assertEquals(listOf(true, false), events)
        }
    }

    @Test fun exceptionPropagatesAfterCleanup() = runBlocking {
        val failure = IllegalStateException()
        val caught = runCatching { progress.scan<Unit>(mutex) { throw failure } }.exceptionOrNull()
        assertSame(failure, caught)
        assertEquals(listOf(true, false), events)
        assertFalse(mutex.isLocked)
    }

    @Test fun queuedCancellationDoesNotChangeActiveDisplay() = runBlocking {
        mutex.lock() // automatic scan
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            progress.scan(mutex) { awaitCancellation() }
        }
        assertTrue(events.isEmpty())
        mutex.unlock()
        yield()
        val queued = launch(start = CoroutineStart.UNDISPATCHED) {
            progress.scan(mutex) { fail() }
        }
        queued.cancelAndJoin()
        assertEquals(listOf(true), events)
        active.cancelAndJoin()
        assertEquals(listOf(true, false), events)
    }

    @Test fun destroyHidesImmediatelyEvenWhileCancellationUnwinds() = runBlocking {
        val screen = CoroutineScope(coroutineContext + SupervisorJob())
        val job = screen.launch(start = CoroutineStart.UNDISPATCHED) {
            progress.scan(mutex) { awaitCancellation() }
        }
        screen.cancel()
        progress.dispose()
        assertEquals(listOf(true, false), events)
        job.join()
        assertEquals(listOf(true, false), events)
    }
}
