package com.zeroagent.app.recovery

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class RecoveryEngineTest {
    private val first = Step(1, 1, "A")
    private var s = Snapshot(first, RunState.ACTIVE, Failure.LOCAL, Effect.LOCAL, 8, 1, 1,
        callsLeft = 1, remainingMicros = 10, quoteMicros = 10)
    private var clock = 10L
    private var reads = 0
    private var result: (Reading) -> Reading? = { it }
    private fun engine(actions: Int = 50, recoveries: Int = 3) =
        RecoveryEngine(1, 100, 20, actions, recoveries, { clock }, { s }) {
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
        assertEquals(Decision.WaitForOwner, e.assess(first))
        assertEquals(0, reads)
        s = s.copy(confirmedAt = 9)
        result = { it.copy(evidence = Evidence.AUTH_REQUIRED) }
        repeat(2) { assertEquals(Decision.WaitForOwner, e.assess(first)) }
        assertEquals(1, reads)
        clock = 12
        s = s.copy(confirmedAt = 11)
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
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        result = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); it }
        val e = engine()
        val task = FutureTask { e.assess(first) }
        Thread(task).start()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            e.expect(Halt.DUPLICATE)
        } finally {
            release.countDown()
        }
        assertTrue(task.get(5, TimeUnit.SECONDS) is Decision.ToPolicy)
        assertEquals(1, reads)
    }
}
