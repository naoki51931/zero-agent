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
    private val source get() = core.Source(current)
    private fun send(reply: Reply, phase: Phase): Request =
        checkNotNull(core.accept(current, reply)).also { assertEquals(phase, it.phase) }

    private fun ready(effect: Effect = Effect.LOCAL): Request {
        now++
        send(source.observation(current.observationId + 1, "site", true), PLAN)
        send(source.proposal("tap", "result", effect), POLICY)
        return send(source.allow(90), READY)
    }

    private fun verify(): Request {
        send(source.dispatch(), SUBMITTED)
        send(source.accepted(), AFTER)
        assertNull(core.accept(current, source.observation(20, "site", true)))
        now++
        assertNull(core.accept(current, source.observation(current.observationId, "site", true)))
        return send(source.observation(current.observationId + 1, "site", true), VERIFY)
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
        send(source.control(STOP), STOPPED)
        assertNull(core.start(winner))
        assertNull(core.start(other.copy(job = "old", issued = 9)))
    }

    @Test fun twoIndependentStepsThenLimit() {
        core.start(job)
        repeat(2) {
            ready()
            val v = verify()
            val verifier = source
            assertNull(core.accept(v, verifier.proposal("done", "ok", Effect.LOCAL)))
            send(source.evidence(v, Verdict.VERIFIED), RECORD_CANDIDATE)
            send(source.control(NEXT), if (it == 0) OBSERVE else LIMIT)
            assertEquals(it + 1, current.actions)
            assertEquals(Route.DEDICATED, current.start.route)
        }
    }

    @Test fun denialAndOutOfOrder() {
        core.start(job)
        assertNull(core.accept(current, source.dispatch()))
        send(source.observation(1, "site", true), PLAN)
        send(source.proposal("fill", "match", Effect.LOCAL), POLICY)
        send(source.deny(), DENIED)
        assertNull(core.accept(current, source.dispatch()))
    }

    @Test fun evidenceMustBelongToThisReceiptAndObservation() {
        core.start(job)
        ready()
        val v = verify()
        val verifier = source
        for (wrong in listOf(v.copy(start = job.copy(job = "b")), v.copy(generation = 7),
            v.copy(operationId = 77), v.copy(requestId = 99), v.copy(observationId = 1),
            v.copy(receiptId = 0), v.copy(start = job.copy(route = Route.GENERIC)))) {
            assertNull(core.accept(v, verifier.evidence(wrong, Verdict.VERIFIED)))
        }
        send(source.evidence(v, Verdict.INCOMPLETE), UNKNOWN_RESULT)
        assertNull(core.accept(v, verifier.evidence(v, Verdict.VERIFIED)))
    }

    @Test fun pauseRevokesPermitAndOldGeneration() {
        core.start(job)
        val old = ready()
        val prior = source
        send(source.control(PAUSE), PAUSED)
        assertNull(core.accept(old, prior.dispatch()))
        send(source.control(RESUME), OBSERVE)
        ready()
        assertNull(core.accept(old, prior.dispatch()))
        assertNull(core.accept(old, prior.control(STOP)))
        send(source.control(STOP), STOPPED)
        assertNotNull(core.start(job.copy(job = "b", issued = now)))
        assertNull(core.accept(old, prior.dispatch()))
    }

    @Test fun onePermitOneSubmission() {
        core.start(job)
        val r = ready()
        val dispatch = core.Source(r).dispatch()
        val replies = race({ core.accept(r, dispatch) }, { core.accept(r, dispatch) })
        assertEquals(1, replies.count { it != null })
        assertEquals(1, current.actions)
        val pending = current
        val executor = source
        send(source.control(STOP), STOPPED)
        assertNull(core.accept(pending, executor.accepted()))
        assertTrue(current.unresolved)
    }

    @Test fun stopWinsOnEitherSideOfDispatch() {
        core.start(job)
        val r = ready()
        val dispatch = core.Source(r).dispatch()
        val stop = core.Source(r).control(STOP)
        val replies = race({ core.accept(r, dispatch) }, { core.accept(r, stop) })
        assertEquals(STOPPED, current.phase)
        assertEquals(replies.first() != null, current.unresolved)
        assertNull(core.accept(r, dispatch))
    }

    @Test fun authenticationRequiresCurrentWaitAndNewReading() {
        core.start(job)
        val wait = send(source.observation(1, "site", false), AUTH_WAIT)
        val wrong = wait.copy(start = job.copy(target = "other"))
        now++
        assertThrows(IllegalArgumentException::class.java) { core.Source(wrong) }
        val first = core.Source(wait).ownerConfirmed()
        assertEquals(CHECK_AUTH, core.accept(wait, first)?.phase)
        assertNull(core.accept(current, source.observation(1, "site", true)))
        now++
        send(source.observation(2, "site", false), AUTH_WAIT)
        assertNull(core.accept(current, first))
        send(source.control(PAUSE), PAUSED)
        send(source.control(RESUME), AUTH_WAIT)
        now++
        assertEquals(CHECK_AUTH, core.accept(current, source.ownerConfirmed())?.phase)
        assertNull(core.accept(current, source.observation(3, "site", true)))
        now++
        send(source.observation(3, "site", true), PLAN)
    }

    @Test fun unknownAcceptanceNeverRetries() {
        for (effect in listOf(Effect.EXTERNAL, Effect.PAID, Effect.GENERATION)) {
            val fixture = AgentCoreTest()
            with(fixture) {
                core.start(job)
                ready(effect)
                send(source.dispatch(), SUBMITTED)
                send(source.unknown(), UNKNOWN_RESULT)
                assertNull(core.accept(current, source.control(RECOVER)))
                assertNull(core.start(job.copy(job = "b")))
            }
        }
    }

    @Test fun recoveryRequiresFreshObservationAndPermission() {
        core.start(job)
        val old = ready()
        val prior = source
        send(source.dispatch(), SUBMITTED)
        send(source.confirmedNotAccepted(), RECOVERY_CANDIDATE)
        send(source.control(RECOVER), OBSERVE)
        assertNull(core.accept(current, source.dispatch()))
        assertNull(core.accept(current, source.observation(1, "site", true)))
        assertNotEquals(old.operationId, ready().operationId)
        assertNull(core.accept(old, prior.dispatch()))
    }

    @Test fun deadlinesAndTimestamps() {
        core.start(job)
        val r = ready()
        val received = now
        now = 9
        val early = source.dispatch()
        now = received + 1
        val future = source.dispatch()
        now = received
        assertNull(core.accept(r, early))
        assertNull(core.accept(r, future))
        now = 90
        send(source.dispatch(), EXPIRED)
        core.start(job.copy(job = "b", issued = now))
        now = 100
        send(source.observation(1, "site", true), EXPIRED)
    }

    @Test fun cancellationAndExceptionCannotImplySuccess() {
        core.start(job)
        send(source.fault(CancellationException()), CANCELLED)
        core.start(job.copy(job = "b"))
        send(source.fault(IllegalStateException()), FAILED)
        core.start(job.copy(job = "c"))
        ready()
        send(source.dispatch(), SUBMITTED)
        send(source.fault(IllegalStateException()), UNKNOWN_RESULT)
    }

    @Test fun pauseAfterSubmissionCannotRestart() {
        core.start(job)
        ready(Effect.PAID)
        val pending = send(source.dispatch(), SUBMITTED)
        val executor = source
        send(source.control(PAUSE), PAUSED)
        assertNull(core.accept(pending, executor.accepted()))
        send(source.control(RESUME), UNKNOWN_RESULT)
    }

    @Test fun stopBeforeDispatchAndLateVerification() {
        core.start(job)
        val permit = ready()
        val dispatcher = source
        send(source.control(STOP), STOPPED)
        assertNull(core.accept(permit, dispatcher.dispatch()))
        assertEquals(0, current.actions)
        core.start(job.copy(job = "b", issued = now))
        ready()
        val v = verify()
        val verifier = source
        send(source.control(STOP), STOPPED)
        assertNull(core.accept(v, verifier.evidence(v, Verdict.VERIFIED)))
        assertTrue(current.unresolved)
    }

    @Test fun unknownRiskIsDeniedAndLateReceiptCannotRetry() {
        core.start(job)
        send(source.observation(1, "site", true), PLAN)
        send(source.proposal("tap", "result", Effect.UNKNOWN), POLICY)
        send(source.allow(90), DENIED)
        core.start(job.copy(job = "b"))
        ready(Effect.GENERATION)
        send(source.dispatch(), SUBMITTED)
        now = 90
        send(source.confirmedNotAccepted(), UNKNOWN_RESULT)
        assertNull(core.accept(current, source.control(RECOVER)))
    }

    private fun reject(vararg replies: Reply) {
        val before = current
        for (reply in replies) {
            assertNull(core.accept(current, reply))
            assertSame(before, current)
        }
    }

    @Test fun previousAttemptCannotClearUnresolvedSubmission() {
        for (risk in listOf(Effect.PAID, Effect.GENERATION, Effect.EXTERNAL)) {
            with(AgentCoreTest()) {
                core.start(job.copy(maxActions = 3))
                ready()
                send(source.dispatch(), SUBMITTED)
                val oldExecutor = source
                val stale = oldExecutor.confirmedNotAccepted()
                send(stale, RECOVERY_CANDIDATE)
                send(source.control(RECOVER), OBSERVE)
                ready(risk)
                send(source.dispatch(), SUBMITTED)
                now++
                reject(stale, oldExecutor.confirmedNotAccepted(), oldExecutor.accepted(),
                    oldExecutor.unknown(), oldExecutor.fault(CancellationException()))
                assertTrue(current.unresolved)
                send(source.unknown(), UNKNOWN_RESULT)
                reject(source.control(RECOVER), stale)
                assertTrue(current.unresolved)
            }
        }
    }

    @Test fun repliesCannotBeRelabelledAcrossJobsTargetsOrRisks() {
        core.start(job)
        val old = source
        val seen = old.observation(1, "site", true)
        send(seen, PLAN)
        val plan = source.proposal("tap", "result", Effect.LOCAL)
        send(plan, POLICY)
        val permit = source.allow(90)
        val deny = source.deny()
        send(source.control(STOP), STOPPED)
        core.start(job.copy(job = "b"))
        reject(seen, old.fault(IllegalStateException()))
        send(source.observation(1, "site", true), PLAN)
        reject(plan)
        send(source.proposal("tap", "result", Effect.LOCAL), POLICY)
        reject(permit, deny)
        send(source.control(STOP), STOPPED)
        core.start(job.copy(job = "c", target = "other"))
        send(source.observation(1, "other", true), PLAN)
        send(source.proposal("charge", "receipt", Effect.PAID), POLICY)
        reject(permit, deny)
        send(source.allow(90), READY)
    }

    @Test fun sameJobNewOperationNeedsOwnPermitEvenAtSameIssueTime() {
        core.start(job)
        send(source.observation(1, "site", true), PLAN)
        send(source.proposal("tap", "result", Effect.LOCAL), POLICY)
        val previous = source
        send(source.control(PAUSE), PAUSED)
        send(source.control(RESUME), OBSERVE)
        now++
        send(source.observation(2, "site", true), PLAN)
        send(source.proposal("generate", "images", Effect.GENERATION), POLICY)
        reject(previous.allow(90), previous.deny(), previous.fault(CancellationException()))
        assertThrows(IllegalArgumentException::class.java) { core.Source(current.copy()) }
        assertThrows(IllegalArgumentException::class.java) { AgentCore { now }.Source(current) }
        send(source.allow(90), READY)
    }

    @Test fun confirmationNeedsTrustedTimeAndExactWait() {
        core.start(job)
        send(source.observation(1, "site", false), AUTH_WAIT)
        val first = source
        val simultaneous = first.ownerConfirmed()
        now += 2
        val future = first.ownerConfirmed()
        now--
        reject(simultaneous, future)
        val valid = first.ownerConfirmed()
        send(valid, CHECK_AUTH)
        reject(valid, source.observation(2, "site", true))
        now++
        send(source.observation(2, "site", false), AUTH_WAIT)
        now++
        reject(valid, first.ownerConfirmed())
        val beforePause = source.ownerConfirmed()
        send(source.control(PAUSE), PAUSED)
        send(source.control(RESUME), AUTH_WAIT)
        now++
        reject(beforePause)
        val beforeStop = source.ownerConfirmed()
        send(source.control(STOP), STOPPED)
        core.start(job.copy(job = "b", issued = now))
        send(source.observation(1, "site", false), AUTH_WAIT)
        now++
        reject(beforeStop)
        send(source.ownerConfirmed(), CHECK_AUTH)
    }

    @Test fun ownerConfirmationThenTwoVerifiedSteps() {
        core.start(job)
        send(source.observation(1, "site", false), AUTH_WAIT)
        now++
        send(source.ownerConfirmed(), CHECK_AUTH)
        repeat(2) {
            ready()
            val v = verify()
            val evidence = source.evidence(v, Verdict.VERIFIED)
            send(evidence, RECORD_CANDIDATE)
            reject(evidence)
            send(source.control(NEXT), if (it == 0) OBSERVE else LIMIT)
        }
    }

    @Test fun duplicateNonAcceptanceConsumedOnce() {
        core.start(job)
        ready(Effect.PAID)
        val attempt = send(source.dispatch(), SUBMITTED)
        val proof = source.confirmedNotAccepted()
        val results = race({ core.accept(attempt, proof) }, { core.accept(attempt, proof) })
        assertEquals(1, results.count { it != null })
        assertEquals(RECOVERY_CANDIDATE, current.phase)
        reject(proof)
    }

    @Test fun stopFencesConfirmationEvenIfConfirmationWinsFirst() {
        core.start(job)
        val wait = send(source.observation(1, "site", false), AUTH_WAIT)
        now++
        val confirmation = source.ownerConfirmed()
        val stop = source.control(STOP)
        race({ core.accept(wait, confirmation) }, { core.accept(wait, stop) })
        assertEquals(STOPPED, current.phase)
        reject(confirmation)
    }
}
