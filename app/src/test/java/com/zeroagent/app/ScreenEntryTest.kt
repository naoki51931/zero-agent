package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ScreenEntryTest {
    @Test fun xNavigationRejectsAiWithoutReplay() = runBlocking {
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var clicks = 0
        var ai = 0
        assertTrue(ScreenEntry.tryStart(this) { run ->
            run.launch {
                val result = XSearchNavigation.prepare(
                    { true },
                    { if (clicks == 0) XSearchNavigation.Screen.OTHER_X else XSearchNavigation.Screen.EDITABLE },
                    { clicks++; true }, { error("unexpected back") },
                    { paused.complete(Unit); resume.await() }
                )
                assertEquals(XSearchNavigation.Outcome.READY, result)
            }
        })
        paused.await()
        assertFalse(ScreenEntry.tryStart(this) { ai++ })
        resume.complete(Unit)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(1, clicks)
        assertEquals(0, ai)
        assertTrue(ScreenEntry.tryStart(this) { ai++ })
        assertEquals(1, ai)
    }

    @Test fun nextAnalysisStillOwnsEntryUntilCancellationCleanup() = runBlocking {
        val parent = SupervisorJob()
        val started = CompletableDeferred<Unit>()
        val cleaned = CompletableDeferred<Boolean>()
        assertTrue(ScreenEntry.tryStart(CoroutineScope(coroutineContext + parent)) { run ->
            run.launch {
                run.launch {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        cleaned.complete(ScreenEntry.busy)
                    }
                }
            }
        })
        started.await()
        assertFalse(ScreenEntry.tryStart(this) { error("unexpected X start") })
        parent.cancelAndJoin()
        assertTrue(cleaned.await())
        assertFalse(ScreenEntry.tryStart(CoroutineScope(parent)) { error("cancelled") })
        assertTrue(ScreenEntry.tryStart(this) {})
    }

    @Test fun exceptionReleasesOwnership() = runBlocking {
        val failure = CompletableDeferred<Throwable>()
        val parent = SupervisorJob()
        val scope = CoroutineScope(coroutineContext + parent + CoroutineExceptionHandler { _, e -> failure.complete(e) })
        assertTrue(ScreenEntry.tryStart(scope) { run -> run.launch { error("fake") } })
        assertEquals("fake", failure.await().message)
        parent.children.toList().joinAll()
        parent.cancel()
        assertTrue(ScreenEntry.tryStart(this) {})
    }

    @Test fun oldReleaseCannotClearNewOwner() {
        val old = checkNotNull(ScreenEntry.acquire())
        assertTrue(ScreenEntry.release(old))
        val current = checkNotNull(ScreenEntry.acquire())
        try {
            assertFalse(ScreenEntry.release(old))
            assertNull(ScreenEntry.acquire())
        } finally {
            assertTrue(ScreenEntry.release(current))
        }
    }
}
