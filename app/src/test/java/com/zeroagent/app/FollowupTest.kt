package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class FollowupTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private var waiting = false
    private var status = "READY"
    private var calls = 0
    private val events = mutableListOf<String>()
    private lateinit var reply: Continuation<String>

    private fun buttonState() = FollowupButtonState(waiting, "answer", status, "key", "model")

    private fun click() = scope.submitFollowup(
        buttonState = ::buttonState,
        setWaiting = {
            waiting = it
            if (it) status = "PLANNING"
            events += "waiting=$it"
        },
        request = {
            calls++
            // Deliberately ignores cancellation, like a late blocking response.
            suspendCoroutine { reply = it }
        },
        onSuccess = { events += it },
        onFailure = { events += "failed" }
    )

    @Test fun requiredInputsAndPlanningStillBlock() {
        assertFalse(FollowupButtonState(false, " ", "READY", "key", "model").enabled)
        assertFalse(FollowupButtonState(false, "answer", "READY", " ", "model").enabled)
        assertFalse(FollowupButtonState(false, "answer", "READY", "key", " ").enabled)
        status = "PLANNING"
        click()
        assertEquals(0, calls)
    }

    @Test fun doubleClickAndModeChangeWhileWaiting() {
        click()
        click()
        status = "READY"
        assertTrue(buttonState().label.contains("AIの応答"))
        assertFalse(buttonState().enabled)
        click()
        assertEquals(1, calls)
        assertEquals(listOf("waiting=true"), events)
        reply.resume("updated")
        assertEquals("回答を送って企画を更新", buttonState().label)
        assertEquals(listOf("waiting=true", "updated", "waiting=false"), events)
    }

    @Test fun failureThenExplicitRetry() {
        click()
        reply.resumeWithException(IllegalStateException())
        assertEquals(listOf("waiting=true", "failed", "waiting=false"), events)
        assertEquals(1, calls)
        status = "FAILED"
        click()
        reply.resume("updated")
        assertEquals(2, calls)
        assertFalse(waiting)
    }

    @Test fun cancellationIsNotFailure() {
        click()
        reply.resumeWithException(CancellationException())
        assertEquals(listOf("waiting=true", "waiting=false"), events)
    }

    @Test fun lateResponseAfterDisposal() {
        click()
        scope.cancel()
        reply.resume("stale")
        click()
        assertEquals(listOf("waiting=true", "waiting=false"), events)
        assertEquals(1, calls)
    }

    @Test fun lateErrorAfterDisposal() {
        click()
        scope.cancel()
        reply.resumeWithException(IllegalStateException())
        assertEquals(listOf("waiting=true", "waiting=false"), events)
    }
}
