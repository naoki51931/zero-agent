package com.zeroagent.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ManualPlanDisplayTest {
    private val display = ManualPlanDisplay()
    private val events = mutableListOf<String>()

    private suspend fun request(load: suspend () -> String) {
        display.request(load, failed = { events.add("failed") }) { events.add("show:$it") }
    }

    @Test fun waitingOnSameScreenShowsOneResult() = runBlocking {
        val reply = CompletableDeferred<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { request { reply.await() } }
        assertTrue(events.isEmpty())
        reply.complete("plan")
        job.join()
        assertEquals(listOf("show:plan"), events)
        assertFalse(display.leave())
    }

    @Test fun leaveDiscardsLateSuccessAndFailure() = runBlocking {
        for (success in listOf(true, false)) {
            val reply = CompletableDeferred<String>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) { request { reply.await() } }
            assertTrue(display.leave())
            assertFalse(display.leave())
            if (success) reply.complete("old") else reply.completeExceptionally(Exception())
            job.join()
            assertTrue(events.isEmpty())
        }
    }

    @Test fun staleResultCannotOverwriteOrInvalidateNewRequest() = runBlocking {
        for (oldFirst in listOf(true, false)) {
            events.clear()
            val old = CompletableDeferred<String>()
            val fresh = CompletableDeferred<String>()
            val first = launch(start = CoroutineStart.UNDISPATCHED) { request { old.await() } }
            val second = launch(start = CoroutineStart.UNDISPATCHED) { request { fresh.await() } }
            if (oldFirst) {
                old.complete("old")
                first.join()
            }
            fresh.complete("new")
            second.join()
            if (!oldFirst) {
                old.complete("old")
                first.join()
            }
            assertEquals(listOf("show:new"), events)
        }
    }

    @Test fun blankAndFailureNeverReachSuccess() = runBlocking {
        request { " \n " }
        request { error("synthetic") }
        assertEquals(listOf("failed", "failed"), events)
    }

    @Test fun cancellationDoesNotReportFailureOrSuccess() = runBlocking {
        val reply = CompletableDeferred<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { request { reply.await() } }
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(display.leave())
        assertTrue(events.isEmpty())
    }
}
