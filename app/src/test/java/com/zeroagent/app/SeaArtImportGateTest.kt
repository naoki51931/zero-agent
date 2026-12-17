package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtImportGateTest {
    private val asset = "a".repeat(64)
    private val other = "b".repeat(64)
    private var checks = 0

    // Each call reads a synthetic snapshot anew. No file lookup or copy.
    private fun resume(
        state: String = "download_requested", requested: String = asset,
        reservation: String = "", since: Long = 123L, saved: Int? = 0
    ): String? {
        val refusal = SeaArtImportGate.refusal("draft", state, since, "abcdefgh.png", asset, requested, reservation, saved)
        if (refusal == null) checks++
        return refusal
    }

    @Test fun completedSetStops() {
        assertEquals("not_pending", resume("x_post_review_pending"))
        assertEquals(0, checks)
    }

    @Test fun unknownGenerationStops() {
        assertEquals("not_pending", resume("generation_submission_unknown"))
        assertEquals(0, checks)
    }

    @Test fun unknownDownloadStops() {
        assertEquals("not_pending", resume("download_intent_unknown"))
        assertEquals(0, checks)
    }

    @Test fun invalidTimeStops() {
        assertEquals("not_pending", resume(since = 0))
        assertEquals(0, checks)
    }

    @Test fun inconsistentReservationStops() {
        assertEquals("copy_outcome_unknown", resume(reservation = other))
        assertEquals(0, checks)
    }

    @Test fun damagedRequestListStops() {
        assertEquals("copy_outcome_unknown", resume(requested = "$other,,$asset"))
        assertEquals(0, checks)
    }

    @Test fun inflatedCountCannotCompleteSet() {
        assertEquals("copy_outcome_unknown", resume(saved = 3))
        assertEquals(0, checks)
    }

    @Test fun fourthRequestAllowsVerification() {
        val ids = listOf(other, "c".repeat(64), "d".repeat(64), asset)
        assertEquals(null, resume(requested = ids.joinToString(","), saved = 3))
        assertEquals(1, checks)
    }

    @Test fun previouslySavedIdCannotBeSelectedAgain() {
        assertEquals("copy_outcome_unknown", resume(requested = "$asset,$other", saved = 1))
        assertEquals(0, checks)
    }

    @Test fun duplicateIdsStop() {
        assertEquals("copy_outcome_unknown", resume(requested = "$asset,$asset", saved = 1))
        assertEquals(0, checks)
    }

    @Test fun restoredReservationBlocksSameId() {
        assertEquals(null, resume())
        repeat(2) { assertEquals("copy_outcome_unknown", resume(reservation = asset)) }
        assertEquals(1, checks)
    }

    @Test fun confirmedRequestAllowsManualVerification() {
        assertEquals(null, resume(requested = "$other,$asset", saved = 1))
        assertEquals(1, checks)
    }
}
