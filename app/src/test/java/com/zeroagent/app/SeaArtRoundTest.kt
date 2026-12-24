package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence.Asset
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtRoundTest {
    private val four = (1..4).map { Asset("id$it", "image$it.png") }

    private fun observe(images: List<Asset>, seen: Boolean = true, busy: Boolean = false,
                        requested: Set<String> = emptySet()) =
        SeaArtGenerationEvidence.evaluateRound(
            setOf("old"), "results", Grid("results", true, listOf(Asset("old", "old.png")) + images),
            seen, busy, failed = false, expired = false, alreadyRequested = requested
        )

    @Test fun lateBusyCannotValidateAnEarlierBatch() {
        assertEquals(Status.WAIT, observe(emptyList(), seen = false).status)
        for (busy in listOf(false, true)) {
            assertEquals(Status.UNKNOWN, observe(four, seen = false, busy = busy).status)
        }
    }

    @Test fun requireFourDistinctNewImages() {
        assertEquals(Status.WAIT, observe(four.take(1)).status)
        assertEquals(Status.WAIT, observe(four + Asset("other", "other.png")).status)
        assertEquals(Status.WAIT, observe(four.take(3) + four.first()).status)
        assertEquals(Status.WAIT, observe(four, requested = setOf("other")).status)
    }

    @Test fun excludeRequestedOnlyAfterCountingTheRound() {
        assertEquals(Status.WAIT, observe(four, busy = true).status)
        for (count in 0..4) {
            val requested = four.take(count).map { it.id }.toSet()
            assertEquals(four.drop(count), observe(four, requested = requested).assets)
        }
    }
}
