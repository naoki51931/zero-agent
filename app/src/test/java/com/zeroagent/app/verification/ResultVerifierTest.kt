package com.zeroagent.app.verification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.zeroagent.app.EpisodeOutcomeVerifier

class ResultVerifierTest {
    private val scope = Scope("job", 1, "generate", "round")
    private val before = Observation(scope, "before", 1)
    private val attempt = Attempt(before, 2, 10)
    private val accepted = Acceptance(attempt, 3)
    private val after = Observation(scope, "after", 4)
    private val complete = Evidence(accepted, after, Finding.COMPLETED)
    private var state: OwnerState? = OwnerState(scope, false)
    private var time = 5L
    private fun verifier(vararg facts: Evidence) =
        ResultVerifier(attempt, { facts.toList() }, { state }, { time })

    private fun check(expected: Verdict, actual: Verdict) {
        assertEquals(expected, actual)
        assertFalse(actual.successMemoryEligible)
        assertFalse(actual.resendAllowed)
    }

    @Test fun independentCompletionOnce() {
        val owner = verifier(complete)
        val result = owner.finish(accepted, after)
        assertEquals(Verdict.VERIFIED, result)
        assertTrue(result.successMemoryEligible)
        check(Verdict.DUPLICATE, owner.finish(accepted, after))
    }

    @Test fun permissionAndAcceptanceAreInsufficient() {
        check(Verdict.NOT_ACCEPTED, verifier().finish(NotAccepted(attempt, 3), null))
        check(Verdict.UNKNOWN, verifier().finish(null, null))
        check(Verdict.UNKNOWN, verifier().finish(accepted, null))
    }

    @Test fun untrustedSignalsCannotIssueEvidence() {
        for (changed in listOf(false, true)) for (llm in listOf(false, true)) {
            val legacy = EpisodeOutcomeVerifier.classify(EpisodeOutcomeVerifier.Evidence(
                "host", "host", "/same", "/same", "a", if (changed) "b" else "a", "text", llm
            ))
            if (changed && llm) assertEquals("success", legacy.outcome)
            check(Verdict.UNKNOWN, verifier().finish(accepted, after))
        }
    }

    @Test fun paidUnknownStaysClosedEvenWhenEvidenceArrivesLate() {
        var facts = emptyList<Evidence>()
        val owner = ResultVerifier(attempt, { facts }, { state }, { time })
        check(Verdict.UNKNOWN, owner.finish(accepted, after))
        facts = listOf(complete)
        check(Verdict.DUPLICATE, owner.finish(accepted, after))
    }

    @Test fun rejectForeignResultsEvenWithIdenticalDisplayIds() {
        for ((foreign, expected) in listOf(
            scope.copy(job = "other") to Verdict.OTHER_JOB,
            scope.copy(generation = 0) to Verdict.OTHER_JOB,
            scope.copy(operation = "other") to Verdict.OTHER_OPERATION,
            scope.copy(target = "other") to Verdict.WRONG_TARGET
        )) {
            val observation = Observation(foreign, after.id, after.at)
            val evidence = Evidence(accepted, observation, Finding.COMPLETED)
            check(expected, verifier(evidence).finish(accepted, after))
            check(expected, verifier(complete).finish(accepted, observation))
        }
    }

    @Test fun identicalFieldsCannotReplaceHandles() {
        val clone = Observation(scope, after.id, after.at)
        check(Verdict.STALE, verifier(complete).finish(accepted, clone))
        check(Verdict.CONFLICT, verifier(complete).finish(Acceptance(attempt, 3), after))
    }

    @Test fun rejectSameOldOrFutureObservation() {
        check(Verdict.SAME_OBSERVATION, verifier(complete).finish(accepted, Observation(scope, before.id, 4)))
        for (at in listOf(1L, 3L, 6L)) {
            val observed = Observation(scope, "new", at)
            check(Verdict.STALE, verifier(Evidence(accepted, observed, Finding.COMPLETED))
                .finish(accepted, observed))
        }
    }

    @Test fun failureConflictAndCancellation() {
        val failed = Evidence(accepted, after, Finding.FAILED)
        check(Verdict.FAILED, verifier(failed).finish(accepted, after))
        check(Verdict.CONFLICT, verifier(failed, complete).finish(accepted, after))
        check(Verdict.CONFLICT, verifier(complete, complete).finish(accepted, after))
        state = OwnerState(scope, true)
        check(Verdict.CANCELLED, verifier(complete).finish(accepted, after))
    }

    @Test fun expiryIncludesSnapshotDelay() {
        val delayed = ResultVerifier(attempt, { time = 10; listOf(complete) }, { state }, { time })
        check(Verdict.EXPIRED, delayed.finish(accepted, after))
        check(Verdict.EXPIRED, verifier(complete).finish(accepted, after))
    }

    @Test fun parallelFinishClaimsOneDecision() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val start = java.util.concurrent.CyclicBarrier(2)
        val owner = verifier(complete)
        try {
            val calls = List(2) {
                pool.submit<Verdict> {
                    start.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    owner.finish(accepted, after)
                }
            }
            val results = calls.map { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1, results.count { it.successMemoryEligible })
            assertEquals(1, results.count { it == Verdict.DUPLICATE })
            assertFalse(results.any { it.resendAllowed })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun rejectionRequiresExactAttemptAndValidTime() {
        fun rejected(origin: Attempt, at: Long) = verifier().finish(NotAccepted(origin, at), null)
        val other = Observation(scope.copy(job = "other"), before.id, before.at)
        check(Verdict.OTHER_JOB, rejected(Attempt(other, 2, 10), 3))
        check(Verdict.CONFLICT, rejected(Attempt(before, 2, 10), 3))
        check(Verdict.STALE, rejected(attempt, 1))
        check(Verdict.STALE, rejected(attempt, 6))
        check(Verdict.NOT_ACCEPTED, rejected(attempt, 2))
        time = 10
        check(Verdict.EXPIRED, rejected(attempt, 3))
    }

    private fun reading(read: () -> List<Evidence>) =
        ResultVerifier(attempt, { read() }, { state }, { time })

    @Test fun failedReadClosesPaidAttempt() {
        val owner = reading { throw java.io.IOException() }
        check(Verdict.UNKNOWN, owner.finish(accepted, after))
        check(Verdict.DUPLICATE, owner.finish(accepted, after))
        check(Verdict.CANCELLED, reading {
            throw java.util.concurrent.CancellationException()
        }.finish(accepted, after))
        check(Verdict.EXPIRED, reading {
            time = 10
            throw java.io.IOException()
        }.finish(accepted, after))
    }

    @Test fun stopDuringReadOverridesCompletionOrError() {
        for (fail in listOf(false, true)) {
            state = OwnerState(scope, false)
            val owner = reading {
                state = OwnerState(scope, true)
                if (fail) error("stopped")
                listOf(complete)
            }
            check(Verdict.CANCELLED, owner.finish(accepted, after))
            check(Verdict.DUPLICATE, owner.finish(accepted, after))
        }
    }

    @Test fun replacementOrMissingOwnerCannotVerify() {
        val owner = reading {
            state = OwnerState(scope.copy(generation = 2), false)
            listOf(complete)
        }
        check(Verdict.OTHER_JOB, owner.finish(accepted, after))
        state = null
        check(Verdict.UNKNOWN, verifier(complete).finish(accepted, after))
    }
}
