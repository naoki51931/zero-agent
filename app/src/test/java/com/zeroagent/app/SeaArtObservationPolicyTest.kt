package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtObservationPolicyTest {
    @Test fun quietEditorAndRecoveryRemainWatched() {
        for (state in listOf("awaiting_editor", "awaiting_prompt_confirmation", "awaiting_generate",
            "awaiting_model_recovery", "awaiting_model_verification", "awaiting_editor_return",
            "awaiting_model_choice_review", "awaiting_download", "download_requested")) {
            assertTrue(state, SeaArtObservationPolicy.watches(state))
        }
    }

    @Test fun neverWatchUnknownPaidOutcomesOrManualLogin() {
        for (state in listOf("", "generation_submission_unknown", "generation_result_unknown",
            "download_intent_unknown", "download_result_unknown", "awaiting_user_login", "x_post_review_pending")) {
            assertFalse(state, SeaArtObservationPolicy.watches(state))
        }
    }

    @Test fun existingEditableFieldWinsOverCompactBar() {
        assertTrue(SeaArtObservationPolicy.shouldOpenComposer(0))
        assertFalse(SeaArtObservationPolicy.shouldOpenComposer(1))
        assertFalse(SeaArtObservationPolicy.shouldOpenComposer(3))
    }

    @Test fun successfulClickWithoutFocusDoesNotRepeatForever() {
        assertTrue(SeaArtObservationPolicy.shouldTapPromptForFocus(false, 0L, 10000L))
        assertFalse(SeaArtObservationPolicy.shouldTapPromptForFocus(false, 10000L, 11500L))
        assertFalse(SeaArtObservationPolicy.shouldTapPromptForFocus(true, 0L, 10000L))
        assertTrue(SeaArtObservationPolicy.shouldTapPromptForFocus(false, 10000L, 15001L))
    }

    @Test fun timeoutPreservesUnknownGenerationOutcome() {
        assertEquals("generation_result_unknown", SeaArtObservationPolicy.timeoutState("awaiting_download"))
        assertEquals("generation_result_unknown", SeaArtObservationPolicy.timeoutState("awaiting_download_detail"))
        assertEquals("", SeaArtObservationPolicy.timeoutState("awaiting_editor"))
        assertTrue(SeaArtObservationPolicy.expired(1L, 900002L))
        assertFalse(SeaArtObservationPolicy.expired(1L, 900001L))
    }
}
