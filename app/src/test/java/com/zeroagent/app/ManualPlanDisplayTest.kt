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

    @Test fun onlySuccessfulUneditedFollowupClearsDraft() = runBlocking {
        val original = "  answer  "
        suspend fun finish(submitted: String?, current: String, plan: String): String {
            var draft = current
            display.request(load = { plan }, failed = {}) {
                if (shouldClearFollowup(submitted, draft)) draft = ""
            }
            return draft
        }
        assertEquals("", finish(original, original, "updated"))
        assertEquals(original, finish(null, original, "initial"))
        assertEquals("answer", finish(original, "answer", "updated"))
        assertEquals(original, finish(original, original, "  "))
    }

    @Test fun editThenRestoreSameTextStillInvalidatesDelivery() = runBlocking {
        val reply = CompletableDeferred<String>()
        var draft = "answer"
        val submitted = draft
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            display.request(load = { reply.await() }, failed = { fail() }) {
                if (shouldClearFollowup(submitted, draft)) draft = ""
            }
        }
        display.leave()
        draft = "edited"
        display.leave()
        draft = submitted
        reply.complete("late")
        job.join()
        assertEquals(submitted, draft)
    }
}
