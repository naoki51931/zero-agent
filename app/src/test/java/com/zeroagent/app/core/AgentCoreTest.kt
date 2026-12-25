package com.zeroagent.app.core

import com.zeroagent.app.core.AgentCore.*
import com.zeroagent.app.core.AgentCore.Control.*
import com.zeroagent.app.core.AgentCore.Phase.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentCoreTest {
    private var now = 10L
    private val core = AgentCore { now }
    private val job = Start("a", "site", Route.DEDICATED, now, 100, 2)
    private val current get() = checkNotNull(core.snapshot())
    private fun send(input: Input, phase: Phase): Request =
        checkNotNull(core.accept(current, input, now)).also { assertEquals(phase, it.phase) }

    private fun ready(effect: Effect = Effect.LOCAL): Request {
        now++
        send(Seen(current.observationId + 1, "site", true), PLAN)
        send(Plan("tap", "result", effect), POLICY)
        return send(Permit(90), READY)
    }

    private fun verify(): Request {
        send(Dispatch, SUBMITTED)
        send(Receipt.ACCEPTED, AFTER)
        assertNull(core.accept(current, Seen(20, "site", true), now))
        now++
        assertNull(core.accept(current, Seen(current.observationId, "site", true), now))
        return send(Seen(current.observationId + 1, "site", true), VERIFY)
    }

    private fun race(first: () -> Request?, second: () -> Request?): List<Request?> {
        val pool = Executors.newFixedThreadPool(2)
        val barrier = CyclicBarrier(2)
        return try {
            listOf(first, second).map { task ->
                pool.submit<Request?> { barrier.await(5, TimeUnit.SECONDS); task() }
            }.map { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun explicitStartIsExclusiveAndCannotBeReplayed() {
        assertNull(core.snapshot())
        val other = job.copy(job = "b", route = Route.GENERIC)
        assertEquals(1, race({ core.start(job) }, { core.start(other) }).count { it != null })
        val winner = current.start
        assertNull(core.start(job))
        send(STOP, STOPPED)
        assertNull(core.start(winner))
        assertNull(core.start(other.copy(job = "old", issued = 9)))
    }

    @Test fun twoIndependentStepsThenLimit() {
        core.start(job)
        repeat(2) {
            ready()
            val v = verify()
            assertNull(core.accept(v, Verdict.VERIFIED, now))
            send(Evidence(v, Verdict.VERIFIED), RECORD_CANDIDATE)
            send(NEXT, if (it == 0) OBSERVE else LIMIT)
            assertEquals(it + 1, current.actions)
            assertEquals(Route.DEDICATED, current.start.route)
        }
    }

    @Test fun denialAndOutOfOrder() {
        core.start(job)
        assertNull(core.accept(current, Dispatch, now))
        send(Seen(1, "site", true), PLAN)
        send(Plan("fill", "match", Effect.LOCAL), POLICY)
        send(Deny, DENIED)
        assertNull(core.accept(current, Dispatch, now))
    }

    @Test fun evidenceMustBelongToThisReceiptAndObservation() {
        core.start(job)
        ready()
        val v = verify()
        for (wrong in listOf(v.copy(start = job.copy(job = "b")), v.copy(generation = 7),
            v.copy(operationId = 77), v.copy(requestId = 99), v.copy(observationId = 1),
            v.copy(receiptId = 0), v.copy(start = job.copy(route = Route.GENERIC)))) {
            assertNull(core.accept(v, Evidence(wrong, Verdict.VERIFIED), now))
        }
        send(Evidence(v, Verdict.INCOMPLETE), UNKNOWN_RESULT)
        assertNull(core.accept(v, Evidence(v, Verdict.VERIFIED), now))
    }

    @Test fun pauseRevokesPermitAndOldGeneration() {
        core.start(job)
        val old = ready()
        send(PAUSE, PAUSED)
        assertNull(core.accept(old, Dispatch, now))
        send(RESUME, OBSERVE)
        ready()
        assertNull(core.accept(old, Dispatch, now))
        assertNull(core.accept(old, STOP, now))
        send(STOP, STOPPED)
        assertNotNull(core.start(job.copy(job = "b", issued = now)))
        assertNull(core.accept(old, Dispatch, now))
    }

    @Test fun onePermitOneSubmission() {
        core.start(job)
        val r = ready()
        val replies = race({ core.accept(r, Dispatch, now) }, { core.accept(r, Dispatch, now) })
        assertEquals(1, replies.count { it != null })
        assertEquals(1, current.actions)
        val pending = current
        send(STOP, STOPPED)
        assertNull(core.accept(pending, Receipt.ACCEPTED, now))
        assertTrue(current.unresolved)
    }

    @Test fun stopWinsOnEitherSideOfDispatch() {
        core.start(job)
        val r = ready()
        val replies = race({ core.accept(r, Dispatch, now) }, { core.accept(r, STOP, now) })
        assertEquals(STOPPED, current.phase)
        assertEquals(replies.first() != null, current.unresolved)
        assertNull(core.accept(r, Dispatch, now))
    }

    @Test fun authenticationRequiresCurrentWaitAndNewReading() {
        core.start(job)
        val wait = send(Seen(1, "site", false), AUTH_WAIT)
        assertNull(core.accept(wait, Confirm("other"), now))
        send(Confirm("site"), CHECK_AUTH)
        assertNull(core.accept(current, Seen(1, "site", true), now))
        now++
        send(Seen(2, "site", false), AUTH_WAIT)
        assertNull(core.accept(wait, Confirm("site"), now))
        send(PAUSE, PAUSED)
        send(RESUME, AUTH_WAIT)
        send(Confirm("site"), CHECK_AUTH)
        assertNull(core.accept(current, Seen(3, "site", true), now))
        now++
        send(Seen(3, "site", true), PLAN)
    }

    @Test fun unknownAcceptanceNeverRetries() {
        for (effect in listOf(Effect.EXTERNAL, Effect.PAID, Effect.GENERATION)) {
            val fixture = AgentCoreTest()
            with(fixture) {
                core.start(job)
                ready(effect)
                send(Dispatch, SUBMITTED)
                send(Receipt.UNKNOWN, UNKNOWN_RESULT)
                assertNull(core.accept(current, RECOVER, now))
                assertNull(core.start(job.copy(job = "b")))
            }
        }
    }

    @Test fun recoveryRequiresFreshObservationAndPermission() {
        core.start(job)
        val old = ready()
        send(Dispatch, SUBMITTED)
        send(Receipt.NOT_ACCEPTED, RECOVERY_CANDIDATE)
        send(RECOVER, OBSERVE)
        assertNull(core.accept(current, Dispatch, now))
        assertNull(core.accept(current, Seen(1, "site", true), now))
        assertNotEquals(old.operationId, ready().operationId)
        assertNull(core.accept(old, Dispatch, now))
    }

    @Test fun deadlinesAndTimestamps() {
        core.start(job)
        val r = ready()
        assertNull(core.accept(r, Dispatch, 9))
        assertNull(core.accept(r, Dispatch, now + 1))
        now = 90
        send(Dispatch, EXPIRED)
        core.start(job.copy(job = "b", issued = now))
        now = 100
        send(Seen(1, "site", true), EXPIRED)
    }

    @Test fun cancellationAndExceptionCannotImplySuccess() {
        core.start(job)
        send(Fault(CancellationException()), CANCELLED)
        core.start(job.copy(job = "b"))
        send(Fault(IllegalStateException()), FAILED)
        core.start(job.copy(job = "c"))
        ready()
        send(Dispatch, SUBMITTED)
        send(Fault(IllegalStateException()), UNKNOWN_RESULT)
    }

    @Test fun pauseAfterSubmissionCannotRestart() {
        core.start(job)
        ready(Effect.PAID)
        val pending = send(Dispatch, SUBMITTED)
        send(PAUSE, PAUSED)
        assertNull(core.accept(pending, Receipt.ACCEPTED, now))
        send(RESUME, UNKNOWN_RESULT)
    }

    @Test fun stopBeforeDispatchAndLateVerification() {
        core.start(job)
        val permit = ready()
        send(STOP, STOPPED)
        assertNull(core.accept(permit, Dispatch, now))
        assertEquals(0, current.actions)
        core.start(job.copy(job = "b", issued = now))
        ready()
        val v = verify()
        send(STOP, STOPPED)
        assertNull(core.accept(v, Evidence(v, Verdict.VERIFIED), now))
        assertTrue(current.unresolved)
    }

    @Test fun unknownRiskIsDeniedAndLateReceiptCannotRetry() {
        core.start(job)
        send(Seen(1, "site", true), PLAN)
        send(Plan("tap", "result", Effect.UNKNOWN), POLICY)
        send(Permit(90), DENIED)
        core.start(job.copy(job = "b"))
        ready(Effect.GENERATION)
        send(Dispatch, SUBMITTED)
        now = 90
        send(Receipt.NOT_ACCEPTED, UNKNOWN_RESULT)
        assertNull(core.accept(current, RECOVER, now))
    }
}
