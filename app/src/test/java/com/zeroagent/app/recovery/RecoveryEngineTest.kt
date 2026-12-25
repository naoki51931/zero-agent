package com.zeroagent.app.recovery

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class RecoveryEngineTest {
    private val first = Step("A", 1, 1, "A")
    private var s = Snapshot(first, RunState.ACTIVE, Failure.LOCAL, Effect.LOCAL, 8, 1, 1,
        callsLeft = 1, remainingMicros = 10, quoteMicros = 10)
    private var clock = 10L
    private var reads = 0
    private var result: (Reading) -> Reading? = { it }
    private fun engine(actions: Int = 50, recoveries: Int = 3) =
        RecoveryEngine("A", 1, 100, 20, actions, recoveries, { clock }, { s }) {
            reads++
            result(Reading(it, reads + 1L, clock, Evidence.CONFIRMED_FAILURE,
                if (s.failure == Failure.RULE_FAILED) first else null))
        }

    private fun RecoveryEngine.expect(reason: Halt) =
        assertEquals(Decision.Stop(reason), assess(s.step))

    private fun RecoveryEngine.rule() =
        assertEquals(Decision.Kind.RULE, (assess(s.step) as Decision.ToPolicy).kind)

    private fun next(site: String, failure: Failure = Failure.LOCAL) {
        s = s.copy(step = s.step.copy(action = s.step.action + 1, site = site),
            failure = failure, failedAt = clock++, actionsUsed = s.actionsUsed + 1)
    }

    @Test fun ruleThenOneVerifiedReplan() {
        val e = engine()
        e.rule()
        e.expect(Halt.DUPLICATE)
        next("A", Failure.RULE_FAILED)
        assertEquals(Decision.Kind.REPLAN, (e.assess(s.step) as Decision.ToPolicy).kind)
        next("A", Failure.RULE_FAILED)
        e.expect(Halt.CALL_LIMIT)
        assertEquals(2, reads)
    }

    @Test fun unrelatedEvidenceCannotReplan() {
        val e = engine()
        e.rule()
        next("A", Failure.RULE_FAILED)
        result = { it.copy(failedRuleFor = first.copy(site = "B")) }
        e.expect(Halt.UNSAFE)
    }

    @Test fun limitsBeforeRead() {
        engine(actions = 1, recoveries = 0).expect(Halt.ACTION_LIMIT)
        engine(recoveries = 0).expect(Halt.RECOVERY_LIMIT)
        s = s.copy(failure = Failure.RULE_FAILED, callsLeft = 0)
        engine().expect(Halt.CALL_LIMIT)
        for (cost in listOf(null, -1L, 11L)) {
            s = s.copy(callsLeft = 1, quoteMicros = cost)
            engine().expect(Halt.COST)
        }
        assertEquals(0, reads)
    }

    @Test fun boundedVirtualLoop() {
        val e = engine()
        repeat(1000) {
            if (it < 3) e.rule() else e.expect(Halt.RECOVERY_LIMIT)
            next("site$it")
        }
        assertEquals(3, reads)
    }

    @Test fun sameAndAlternating() {
        engine().apply { rule(); next("A"); expect(Halt.REPEAT) }
        engine().apply { rule(); next("B"); rule(); next("A"); expect(Halt.CYCLE) }
    }

    @Test fun unknownPaidAtLimitStillNeedsReview() {
        s = s.copy(effect = Effect.PAID, failure = Failure.UNKNOWN)
        engine(actions = 1).expect(Halt.MANUAL_REVIEW)
    }

    @Test fun unknownStaysManualAcrossReplanning() {
        for (effect in Effect.entries) {
            val e = engine()
            s = s.copy(effect = effect, failure = Failure.UNKNOWN)
            e.expect(Halt.MANUAL_REVIEW)
            next("A", Failure.RULE_FAILED)
            e.expect(Halt.MANUAL_REVIEW)
        }
        assertEquals(0, reads)
    }

    @Test fun noAutomaticFallback() {
        for (failure in listOf(Failure.BALANCE, Failure.RATE, Failure.TRANSPORT, Failure.MALFORMED)) {
            s = s.copy(failure = failure)
            engine().expect(Halt.valueOf(failure.name))
        }
        s = s.copy(failure = Failure.LOCAL, effect = Effect.SEARCH_SUBMITTED)
        engine().expect(Halt.OBSERVE_ONLY)
        s = s.copy(effect = Effect.GENERATION)
        engine().expect(Halt.UNSAFE)
        assertEquals(0, reads)
    }

    @Test fun authenticationNeedsFreshConfirmationAndRead() {
        val e = engine()
        s = s.copy(failure = Failure.AUTH)
        val initial = e.assess(first) as Decision.WaitForOwner
        assertEquals(0, reads)
        clock = 12
        s = s.copy(confirmation = Confirmation(initial, 11))
        result = { it.copy(evidence = Evidence.AUTH_REQUIRED) }
        val again = e.assess(first) as Decision.WaitForOwner
        assertNotSame(initial, again)
        assertSame(again, e.assess(first))
        assertEquals(1, reads)
        clock = 15
        s = s.copy(confirmation = Confirmation(initial, 14))
        assertSame(again, e.assess(first))
        s = s.copy(confirmation = Confirmation(again, 14))
        result = { it.copy(evidence = Evidence.AUTHENTICATED) }
        e.rule()
    }

    @Test fun staleInputs() {
        assertEquals(Decision.Stop(Halt.STALE_ACTION), engine().assess(first.copy(action = 0)))
        result = { it.copy(id = 1) }
        engine().expect(Halt.STALE_READ)
        result = { it.copy(takenAt = 9) }
        engine().expect(Halt.STALE_READ)
        result = { it.copy(evidence = Evidence.UNKNOWN) }
        engine().expect(Halt.UNKNOWN)
        clock = 29
        engine().expect(Halt.STALE_ACTION)
    }

    @Test fun lateReadsDiscarded() {
        for (state in listOf(RunState.STOPPED, RunState.CANCELLED, RunState.UNKNOWN)) {
            s = s.copy(state = RunState.ACTIVE)
            result = { s = s.copy(state = state); it }
            engine().expect(Halt.valueOf(state.name))
        }
        s = s.copy(state = RunState.ACTIVE)
        result = { s = s.copy(step = first.copy(generation = 2)); it }
        engine().expect(Halt.STALE_ACTION)
        s = s.copy(step = first, failedAt = 98)
        clock = 99
        result = { clock = 100; it }
        engine().expect(Halt.EXPIRED)
    }

    @Test fun acquisitionFailures() {
        result = { null }
        engine().expect(Halt.UNAVAILABLE)
        result = { error("offline") }
        engine().expect(Halt.UNAVAILABLE)
        result = { throw java.util.concurrent.CancellationException() }
        engine().expect(Halt.CANCELLED)
    }

    @Test fun concurrentDuplicate() {
        assertSingleProposal(engine())
    }

    @Test fun jobCollision() {
        fun target(job: String) = Step(job, 1, 1, "A")
        s = s.copy(step = target("B"))
        assertEquals(Decision.Stop(Halt.STALE_ACTION), engine().assess(target("A")))
    }

    @Test fun localCannotClearAuth() {
        val e = engine()
        s = s.copy(failure = Failure.AUTH)
        assertTrue(e.assess(first) is Decision.WaitForOwner)
        s = s.copy(failure = Failure.LOCAL)
        assertTrue(e.assess(first) is Decision.WaitForOwner)
    }

    @Test fun reclassificationCannotReplan() {
        val e = engine()
        e.rule()
        next("A", Failure.AUTH)
        assertTrue(e.assess(s.step) is Decision.WaitForOwner)
        s = s.copy(failure = Failure.RULE_FAILED)
        assertTrue(e.assess(s.step) is Decision.WaitForOwner)
    }

    private fun initialApproval(at: Long) {
        s = s.copy(failure = Failure.AUTH, confirmation = Confirmation(Decision.WaitForOwner(first, 8, 8), at))
        result = { it.copy(evidence = Evidence.AUTHENTICATED, takenAt = ++clock) }
        assertTrue(engine().assess(first) is Decision.WaitForOwner)
        assertEquals(0, reads)
    }

    @Test fun earlierApproval() = initialApproval(9)
    @Test fun simultaneousApproval() = initialApproval(10)

    @Test fun differentTargetCannotResume() {
        val e = engine()
        s = s.copy(failure = Failure.AUTH)
        val wait = e.assess(first) as Decision.WaitForOwner
        clock = 12
        s = s.copy(step = first.copy(site = "B"), confirmation = Confirmation(wait, 11))
        result = { it.copy(evidence = Evidence.AUTHENTICATED) }
        assertFalse(e.assess(s.step) is Decision.ToPolicy)
    }

    @Test fun interruptionCancels() {
        result = { throw InterruptedException() }
        try {
            engine().expect(Halt.CANCELLED)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    private fun RecoveryEngine.beginAuth(): Decision.WaitForOwner {
        s = s.copy(failure = Failure.AUTH, confirmation = null)
        return assess(first) as Decision.WaitForOwner
    }

    private fun RecoveryEngine.confirm() {
        val wait = beginAuth()
        s = s.copy(confirmation = Confirmation(wait, ++clock))
        clock++
        result = { it.copy(evidence = Evidence.AUTHENTICATED) }
    }

    @Test fun proofTimeAndFreshRetry() {
        val e = engine()
        val wait = e.beginAuth()
        for (at in listOf(9L, 10L)) {
            s = s.copy(confirmation = Confirmation(wait, at))
            assertSame(wait, e.assess(first))
        }
        s = s.copy(confirmation = Confirmation(wait, 12))
        val fresh = e.assess(first) as Decision.WaitForOwner
        clock = 13
        assertSame(fresh, e.assess(first))
        assertEquals(0, reads)
        s = s.copy(confirmation = Confirmation(fresh, 12))
        result = { it.copy(evidence = Evidence.AUTHENTICATED) }
        e.rule()
    }

    @Test fun anotherWaitOnIdenticalStepCannotConfirm() {
        val e = engine()
        val wait = e.beginAuth()
        val foreign = engine().beginAuth()
        clock = 12
        s = s.copy(confirmation = Confirmation(foreign, 11))
        assertSame(wait, e.assess(first))
        assertEquals(0, reads)
    }

    @Test fun exactOwnerAndIndependentReading() {
        for (other in listOf(first.copy(jobId = "B"), first.copy(generation = 2),
            first.copy(action = 2), first.copy(site = "B"))) {
            val e = engine()
            e.confirm()
            val original = s
            s = s.copy(step = other)
            e.expect(Halt.STALE_ACTION)
            s = original.copy(confirmation = Confirmation(Decision.WaitForOwner(other, 8, 10), clock - 1))
            assertTrue(e.assess(first) is Decision.WaitForOwner)
            s = original
            result = { it.copy(step = other, evidence = Evidence.AUTHENTICATED) }
            e.expect(Halt.STALE_READ)
        }
        assertEquals(4, reads)
    }

    @Test fun authenticationEvidenceMustFollowConfirmation() {
        engine().apply {
            confirm()
            clock--
            expect(Halt.STALE_READ)
        }
        engine().apply {
            confirm()
            result = { it }
            expect(Halt.UNKNOWN)
        }
        engine().apply {
            confirm()
            result = { it.copy(id = 1, evidence = Evidence.AUTHENTICATED) }
            expect(Halt.STALE_READ)
        }
    }

    @Test fun waitingNeverOverridesTerminalState() {
        for (state in listOf(RunState.STOPPED, RunState.CANCELLED)) {
            engine().apply {
                beginAuth()
                s = s.copy(state = state)
                expect(Halt.valueOf(state.name))
                s = s.copy(state = RunState.ACTIVE)
            }
        }
        engine().apply {
            beginAuth()
            s = s.copy(effect = Effect.PAID, failure = Failure.UNKNOWN)
            expect(Halt.MANUAL_REVIEW)
        }
        s = s.copy(effect = Effect.LOCAL)
        engine().apply {
            beginAuth()
            clock = 100
            expect(Halt.EXPIRED)
        }
        assertEquals(0, reads)
    }

    @Test fun concurrentConfirmationProducesOneProposal() {
        val e = engine()
        e.confirm()
        assertSingleProposal(e)
    }

    private fun assertSingleProposal(e: RecoveryEngine) {
        val evidence = result
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        result = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            evidence(it)
        }
        val task = FutureTask { e.assess(first) }
        Thread(task).start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            e.expect(Halt.DUPLICATE)
        } finally {
            release.countDown()
        }
        assertTrue(task.get(5, TimeUnit.SECONDS) is Decision.ToPolicy)
        e.expect(Halt.DUPLICATE)
        assertEquals(1, reads)
    }
}
