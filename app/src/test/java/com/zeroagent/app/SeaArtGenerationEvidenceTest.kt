package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence.Asset
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeaArtGenerationEvidenceTest {
    private val old = Asset("old", "old-card.png")
    private val new = Asset("new", "new-card.png")
    private val scope = "verified result grid"
    private fun grid(vararg assets: Asset?) = Grid(scope, true, assets.toList())
    private fun outcome(g: Grid? = grid(old, new), sawBusy: Boolean = true, busy: Boolean = false,
        failed: Boolean = false, expired: Boolean = false, requested: Set<String> = emptySet()) =
        SeaArtGenerationEvidence.evaluate(setOf(old.id), scope, g, sawBusy, busy, failed, expired, requested)

    @Test fun explicitEmptyGridIsDifferentFromMissingOrIncomplete() {
        assertEquals(emptySet<String>(), SeaArtGenerationEvidence.baseline(grid()))
        assertNull(SeaArtGenerationEvidence.baseline(null))
        assertNull(SeaArtGenerationEvidence.baseline(Grid(scope, false, listOf(old))))
        assertNull(SeaArtGenerationEvidence.baseline(grid(old, null)))
    }
    @Test fun clickWithoutBusyEvidenceNeverVerifiesResult() {
        assertEquals(Status.WAIT, outcome(sawBusy = false).status)
        assertEquals(Status.WAIT, outcome(busy = true).status)
    }
    @Test fun mixedOldNewAndDuplicateNodesReturnOnlyOneFreshIdentity() {
        assertEquals(listOf(new), outcome(grid(old, new, new)).assets)
    }
    @Test fun aReplacedPageOfOlderResultsIsNotProofOfGeneration() {
        assertEquals(Status.WAIT, outcome(grid(new)).status)
    }
    @Test fun previouslyRequestedAssetIsNeverReturnedAgain() {
        assertEquals(Status.WAIT, outcome(requested = setOf(new.id)).status)
    }
    @Test fun ambiguousAndDifferentGridRemainUnverified() {
        assertEquals(Status.WAIT, outcome(grid(old, new, null)).status)
        assertEquals(Status.WAIT, outcome(Grid("another grid", true, listOf(new))).status)
    }
    @Test fun failureAndTimeoutNeverReturnAssets() {
        assertEquals(Status.FAILED, outcome(failed = true).status)
        assertEquals(Status.UNKNOWN, outcome(expired = true).status)
        assertEquals(emptyList<Asset>(), outcome(expired = true).assets)
    }
    @Test fun exactFileNameAndTimeAfterIntentAreBothRequired() {
        assertEquals(true, SeaArtGenerationEvidence.matchesDownload("new-card.png", "new-card.png", 100, 101))
        assertEquals(false, SeaArtGenerationEvidence.matchesDownload("new-card.png", "old-card.png", 100, 101))
        assertEquals(false, SeaArtGenerationEvidence.matchesDownload("new-card.png", "new-card.png", 100, 99))
        assertEquals(false, SeaArtGenerationEvidence.matchesDownload("new-card.png", "new-card.png", 100, 100))
    }
    @Test fun stableAssetIgnoresTransientQueryAndRejectsUntrustedUrls() {
        val first = SeaArtGenerationEvidence.asset("https://img.seaart.ai/jobs/ab123456.png?signature=a")
        assertEquals("ab123456.png", first?.fileName)
        assertEquals(first, SeaArtGenerationEvidence.asset("https://img.seaart.ai/jobs/ab123456.png?signature=b"))
        assertNull(SeaArtGenerationEvidence.asset("https://seaart.ai.example.org/jobs/ab123456.png"))
        assertNull(SeaArtGenerationEvidence.asset("https://img.seaart.ai/jobs/unknown"))
    }

    @Test fun laterTimestampCannotReplaceAnExactDownloadName() {
        fun matches(name: String, modified: Long) =
            SeaArtGenerationEvidence.matchesDownload("image.png", name, 200L, modified)
        for (time in listOf(0L, 199L, 200L)) assertEquals(false, matches("image.png", time))
        for (name in listOf("image (1).png", "image（1）.png", "other.png"))
            assertEquals(false, matches(name, 201L))
        assertEquals(true, matches("image.png", 201L))
    }
}
