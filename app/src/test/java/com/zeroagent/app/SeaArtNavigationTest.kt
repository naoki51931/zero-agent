package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test
import com.zeroagent.app.SeaArtNavigation.Page
import com.zeroagent.app.SeaArtNavigation.ReturnStep

class SeaArtNavigationTest {
    @Test fun detailLinksDoNotDetermineCurrentPage() {
        assertEquals(Page.EDITOR, SeaArtNavigation.page("www.seaart.ai/ja/create/image"))
        assertEquals(Page.DETAIL, SeaArtNavigation.page("https://www.seaart.ai/ja/models/detail/123"))
        assertEquals(Page.SEAART_OTHER, SeaArtNavigation.page("https://seaart.ai/ja/?link=/models/detail/123"))
        assertEquals(Page.OTHER, SeaArtNavigation.page("https://seaart.ai.evil.test/ja/create/image"))
        assertEquals(Page.OTHER, SeaArtNavigation.page("https://other.test/ja/models/detail/123"))
        assertEquals(Page.OTHER, SeaArtNavigation.page("https://seaart.ai@other.test/ja/models/detail/123"))
        assertFalse(SeaArtNavigation.editor(Page.DETAIL, true))
        assertFalse(SeaArtNavigation.editor(Page.SEAART_OTHER, true))
        assertTrue(SeaArtNavigation.editor(Page.UNKNOWN, true))
    }
    @Test fun boundedRecoveryDoesNotRepeatBackAndRequiresEditorProof() {
        assertEquals(ReturnStep.BACK, SeaArtNavigation.recovery(Page.DETAIL, false, false, 0))
        assertEquals(ReturnStep.WAIT, SeaArtNavigation.recovery(Page.DETAIL, false, true, 1500))
        assertEquals(ReturnStep.WAIT, SeaArtNavigation.recovery(Page.UNKNOWN, false, true, 3000))
        assertEquals(ReturnStep.RESUME, SeaArtNavigation.recovery(Page.EDITOR, true, true, 4500))
        assertEquals(ReturnStep.STOP, SeaArtNavigation.recovery(Page.DETAIL, false, true, 15000))
        assertEquals(ReturnStep.STOP, SeaArtNavigation.recovery(Page.UNKNOWN, false, false, 15000))
        assertEquals(ReturnStep.STOP, SeaArtNavigation.recovery(Page.EDITOR, true, true, -1))
    }
    @Test fun noPaidResultRecoveryOrRetry() {
        for (state in SeaArtObservationPolicy.resultStates + setOf("generation_submission_unknown",
            "download_requested", "generation_result_unknown", "download_intent_unknown")) {
            assertFalse(SeaArtNavigation.detailRecoveryStates.contains(state))
        }
        assertFalse(SeaArtObservationPolicy.watches("editor_return_failed"))
        assertTrue(SeaArtObservationPolicy.watches(SeaArtLora.VERIFY))
    }
}
