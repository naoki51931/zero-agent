package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerateGuard.Submission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SeaArtGenerateSubmissionTest {
    private val db = mutableMapOf("seaartPendingState" to "awaiting_generate")
    private var commits = 0
    private var calls = 0
    private var writable = true

    // Reconstruct the step on every invocation to simulate restart from durable state.
    private fun submit(valid: () -> Boolean = { true }, response: Boolean = true): Submission {
        val step = SeaArtIrreversibleStep(
            readState = { db.getValue("seaartPendingState") },
            persist = {
                commits++
                if (writable) db.putAll(it)
                writable
            },
            accept = { db["seaartPendingState"] = it }
        )
        return SeaArtGenerateGuard.submit(step, "seaartGenerationBaseline" to "old",
            "seaartGenerationScope" to "results", valid = valid) {
            calls++
            response
        }
    }

    private fun assertLocked(expectedCalls: Int) {
        assertEquals("generation_submission_unknown", db["seaartPendingState"])
        assertEquals("old", db["seaartGenerationBaseline"])
        assertEquals(Submission.NOT_COMMITTED, submit())
        assertEquals(1, commits)
        assertEquals(expectedCalls, calls)
    }

    @Test fun staleBeforeCommitLeavesNoIntentOrBaseline() {
        assertEquals(Submission.PREFLIGHT_REJECTED, submit(valid = { false }))
        assertEquals(mapOf("seaartPendingState" to "awaiting_generate"), db)
        assertEquals(0, commits)
        assertEquals(0, calls)
    }

    @Test fun changedAfterCommitDoesNotDispatchOrUnlock() {
        assertEquals(Submission.LOCKED, submit(valid = { commits == 0 }))
        assertLocked(0)
    }

    @Test fun failedPersistenceNeverDispatches() {
        writable = false
        assertEquals(Submission.NOT_COMMITTED, submit())
        assertFalse(db.containsKey("seaartGenerationBaseline"))
        assertEquals(0, calls)
    }

    @Test fun interruptedAfterCommitCannotReplay() {
        val interrupted = runCatching {
            submit(valid = { if (commits > 0) throw InterruptedException() else true })
        }.exceptionOrNull()
        assertEquals(InterruptedException::class.java, interrupted?.javaClass)
        assertLocked(0)
    }

    @Test fun unconfirmedDispatchIsNotPreflightRejection() {
        assertEquals(Submission.UNKNOWN, submit(response = false))
        assertLocked(1)
    }

    @Test fun stableChecksBracketTheCommit() {
        val order = mutableListOf<Int>()
        assertEquals(Submission.ACCEPTED, submit(valid = { order.add(commits) }))
        assertEquals(listOf(0, 1), order)
        assertEquals("awaiting_download", db["seaartPendingState"])
        assertEquals(1, calls)
    }
}
