package com.zeroagent.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaArtRunTest {
    private val run = SeaArtRun("draft", "1")

    @Test fun priorProposalExpiresEvenAfterCompletionOrStop() {
        assertFalse(run.allowsGeneric(run.copy(since = "2"), "x_post_review_pending") { false })
        assertFalse(run.allowsGeneric(run.copy(draftId = "other"), "") { false })
    }

    @Test fun holdsBlockSeaArtButAllowUnrelatedScreens() {
        for (state in listOf("awaiting_create", SeaArtAuthGate.WAITING_STATE, "awaiting_generate",
                "generation_submission_unknown", "generation_result_unknown", "download_requested",
                "download_intent_unknown", "download_result_unknown")) {
            assertFalse(state, run.allowsGeneric(run, state) { true })
            assertTrue(state, run.allowsGeneric(run, state) { false })
        }
    }

    @Test fun freshTaskAfterCompletionOrStop() {
        assertTrue(run.allowsGeneric(run, "x_post_review_pending") { true })
        assertTrue(run.allowsGeneric(run, "") { true })
    }
}
