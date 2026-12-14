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
    private val receipt = SeaArtGenerationEvidence.Receipt("list", "job")
    private val batch = listOf(new) + (2..4).map { Asset("new$it", "new-card$it.png") }
    private val results = SeaArtGenerationEvidence.JobResults(receipt, batch.map { it.id }.toSet())
    private val scope = "verified result grid"
    private fun grid(vararg assets: Asset?) = Grid(scope, true, assets.toList())
    private val verified = Grid(scope, true, listOf(old) + batch, receipt.listId, results)
    private fun outcome(g: Grid? = verified, sawBusy: Boolean = true, busy: Boolean = false,
        failed: Boolean = false, expired: Boolean = false, requested: Set<String> = emptySet()) =
        SeaArtGenerationEvidence.evaluate(setOf(old.id), scope, g, sawBusy, busy, failed, expired, requested, receipt)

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
        assertEquals(batch, outcome(verified.copy(assets = verified.assets + new)).assets)
    }
    @Test fun newlyVisibleOldImagesAreNotJobEvidence() {
        val scrolled = (1..4).map { Asset("hidden$it", "hidden$it.png") }
        assertEquals(Status.WAIT, outcome(Grid(scope, true, listOf(old) + scrolled)).status)
    }
    @Test fun missingOldIdAndReappearanceUseTheOriginalBaseline() {
        val second = Asset("second", "second-old.png")
        val before = requireNotNull(SeaArtGenerationEvidence.baseline(grid(old, second)))
        fun observe(assets: List<Asset>) = SeaArtGenerationEvidence.evaluate(
            before, scope, verified.copy(assets = assets), true, false, false, false, emptySet(), receipt)
        assertEquals(Status.WAIT, observe(batch + old).status)
        assertEquals(Status.WAIT, observe(listOf(second, old, old)).status)
        assertEquals(batch.reversed(), observe(listOf(second) + batch.reversed() + old).assets)
        assertEquals(setOf(old.id, second.id), before)
    }
    @Test fun allFourMustBelongToThisListAndAcceptedJob() {
        val other = receipt.copy(jobId = "other")
        for (g in listOf(
            verified.copy(scope = "other"), verified.copy(listId = "other"),
            verified.copy(results = results.copy(receipt = other)), verified.copy(results = null),
            verified.copy(complete = false), verified.copy(assets = verified.assets + null),
            verified.copy(assets = verified.assets.dropLast(1) + new),
            verified.copy(assets = verified.assets + Asset("extra", "extra.png")),
            verified.copy(results = results.copy(ids = results.ids - new.id + old.id))
        )) assertEquals(Status.WAIT, outcome(g).status)
        assertEquals(Status.WAIT, SeaArtGenerationEvidence.evaluate(
            setOf(old.id), scope, verified, true, false, false, false, emptySet()).status)
    }
    @Test fun aReplacedPageOfOlderResultsIsNotProofOfGeneration() {
        assertEquals(Status.WAIT, outcome(grid(new)).status)
    }
    @Test fun previouslyRequestedAssetIsNeverReturnedAgain() {
        assertEquals(batch.drop(1), outcome(requested = setOf(new.id)).assets)
        assertEquals(Status.WAIT, outcome(requested = results.ids).status)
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
}
