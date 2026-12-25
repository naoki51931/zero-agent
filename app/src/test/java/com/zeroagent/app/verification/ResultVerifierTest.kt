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
    private var time = 5L
    private fun verifier(vararg facts: Evidence) =
        ResultVerifier(attempt, { facts.toList() }, { time })

    private fun check(expected: Verdict, actual: Verdict) {
        assertEquals(expected, actual)
        assertFalse(actual.successMemoryEligible)
        assertFalse(actual.resendAllowed)
    }

    @Test fun independentCompletionOnce() {
        val owner = verifier(complete)
        val result = owner.finish(accepted, after, false)
        assertEquals(Verdict.VERIFIED, result)
        assertTrue(result.successMemoryEligible)
        check(Verdict.DUPLICATE, owner.finish(accepted, after, false))
    }

    @Test fun permissionAndAcceptanceAreInsufficient() {
        check(Verdict.NOT_ACCEPTED, verifier().finish(NotAccepted, null, false))
        check(Verdict.UNKNOWN, verifier().finish(null, null, false))
        check(Verdict.UNKNOWN, verifier().finish(accepted, null, false))
    }

    @Test fun untrustedSignalsCannotIssueEvidence() {
        for (changed in listOf(false, true)) for (llm in listOf(false, true)) {
            val legacy = EpisodeOutcomeVerifier.classify(EpisodeOutcomeVerifier.Evidence(
                "host", "host", "/same", "/same", "a", if (changed) "b" else "a", "text", llm
            ))
            if (changed && llm) assertEquals("success", legacy.outcome)
            check(Verdict.UNKNOWN, verifier().finish(accepted, after, false))
        }
    }

    @Test fun paidUnknownStaysClosedEvenWhenEvidenceArrivesLate() {
        var facts = emptyList<Evidence>()
        val owner = ResultVerifier(attempt, { facts }, { time })
        check(Verdict.UNKNOWN, owner.finish(accepted, after, false))
        facts = listOf(complete)
        check(Verdict.DUPLICATE, owner.finish(accepted, after, false))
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
            check(expected, verifier(evidence).finish(accepted, after, false))
            check(expected, verifier(complete).finish(accepted, observation, false))
        }
    }

    @Test fun identicalFieldsCannotReplaceHandles() {
        val clone = Observation(scope, after.id, after.at)
        check(Verdict.STALE, verifier(complete).finish(accepted, clone, false))
        check(Verdict.CONFLICT, verifier(complete).finish(Acceptance(attempt, 3), after, false))
    }

    @Test fun rejectSameOldOrFutureObservation() {
        check(Verdict.SAME_OBSERVATION, verifier(complete).finish(accepted, Observation(scope, before.id, 4), false))
        for (at in listOf(1L, 3L, 6L)) {
            val observed = Observation(scope, "new", at)
            check(Verdict.STALE, verifier(Evidence(accepted, observed, Finding.COMPLETED))
                .finish(accepted, observed, false))
        }
    }

    @Test fun failureConflictAndCancellation() {
        val failed = Evidence(accepted, after, Finding.FAILED)
        check(Verdict.FAILED, verifier(failed).finish(accepted, after, false))
        check(Verdict.CONFLICT, verifier(failed, complete).finish(accepted, after, false))
        check(Verdict.CONFLICT, verifier(complete, complete).finish(accepted, after, false))
        check(Verdict.CANCELLED, verifier(complete).finish(accepted, after, true))
    }

    @Test fun expiryIncludesSnapshotDelay() {
        val delayed = ResultVerifier(attempt, { time = 10; listOf(complete) }, { time })
        check(Verdict.EXPIRED, delayed.finish(accepted, after, false))
        check(Verdict.EXPIRED, verifier(complete).finish(accepted, after, false))
    }
}
