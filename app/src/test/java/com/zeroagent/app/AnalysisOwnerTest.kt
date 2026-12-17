package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class AnalysisOwnerTest {
    private val owner = AnalysisOwner()

    @Test fun normalCompletionReleasesOnlyOnce() {
        val ticket = owner.begin()
        assertTrue(owner.pending)
        assertTrue(owner.owns(ticket))
        owner.finish(ticket)
        assertFalse(owner.pending)
        assertFalse(owner.owns(ticket))
    }

    @Test fun manualFeedbackDoesNotBlockOrOutliveAnotherRequest() {
        val manual = owner.begin()
        owner.finish(manual)
        val feedback = owner.observe()
        assertFalse(owner.pending)
        assertTrue(owner.owns(feedback))
        val next = owner.begin()
        assertFalse(owner.owns(feedback))
        assertTrue(owner.owns(next))
    }

    @Test fun stopDiscardsManualProposalAndFeedback() {
        val manual = owner.begin()
        owner.invalidate()
        assertFalse(owner.owns(manual))
        val observation = owner.observe()
        owner.invalidate()
        assertFalse(owner.owns(observation))
        assertFalse(owner.pending)
    }

    @Test fun previousStepFinallyCannotReleaseNextStep() {
        val first = owner.begin()
        owner.finish(first)
        val next = owner.begin()
        owner.finish(first)
        assertTrue(owner.pending)
        assertTrue(owner.owns(next))
    }

    @Test fun delayedResultOrFailureCannotWriteAfterStopOrRestart() {
        for (restart in listOf(false, true)) {
            for (failure in listOf(null, CancellationException(), IllegalStateException())) {
                val old = owner.begin()
                owner.invalidate()
                val next = if (restart) owner.begin() else null
                var remaining = if (restart) 50 else 0
                var running = restart
                var records = 0
                try {
                    if (failure != null) throw failure
                    if (owner.owns(old)) {
                        records++
                        remaining--
                    }
                } catch (e: Exception) {
                    if (owner.owns(old)) running = false
                } finally {
                    owner.finish(old)
                }
                assertEquals(0, records)
                assertEquals(if (restart) 50 else 0, remaining)
                assertEquals(restart, running)
                assertEquals(restart, owner.pending)
                if (next != null) owner.finish(next)
            }
        }
    }
}
