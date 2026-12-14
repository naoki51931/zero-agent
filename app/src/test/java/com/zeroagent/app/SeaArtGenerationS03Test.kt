package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence.Asset
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Characterizes main's blind spot. NEW_RESULTS here is an observation, never authorization. */
class SeaArtGenerationS03Test {
    private val evidence = SeaArtGenerationEvidence
    private val heading = "generation results"
    private val old = listOf(Asset("a", "a.png"), Asset("b", "b.png"))
    private val extra = (1..4).map { Asset("item$it", "item$it.png") }
    private val initial = Grid(heading, true, old)
    private val before = requireNotNull(evidence.baseline(initial))
    private val expanded = initial.copy(assets = old + extra)

    private fun observe(grid: Grid, sawBusy: Boolean = true, busy: Boolean = false) =
        evidence.evaluate(before, heading, grid, sawBusy, busy, false, false, emptySet())

    @Test fun firstVisibleOldBatchIsCurrentlyMisclassifiedLikeAGenuineBatch() {
        // Only the fixture author knows which list and batch produced each item.
        // The Android grid projects both histories to the same visible metadata.
        val scrolledHistory = initial.copy(assets = old + extra.reversed() + extra.last())
        val genuineBatch = observe(expanded)
        val falsePositive = observe(scrolledHistory)
        assertEquals(Status.NEW_RESULTS, falsePositive.status)
        assertEquals(extra.reversed(), falsePositive.assets)
        assertEquals(extra.toSet(), genuineBatch.assets.toSet())
        assertEquals(genuineBatch.assets.toSet(), falsePositive.assets.toSet())
        assertEquals(extra.last(), evidence.uniqueDownloadCandidate(falsePositive, scrolledHistory))
    }

    @Test fun missingThenReturningOldItemsDoNotReplaceTheOriginalBaseline() {
        val missing = initial.copy(assets = old.drop(1) + extra)
        assertEquals(Status.WAIT, observe(missing).status)
        assertEquals(Status.WAIT, observe(initial.copy(assets = old.reversed() + old.first())).status)
        assertEquals(setOf("a", "b"), before)
        assertEquals(extra, observe(expanded).assets)
    }

    @Test fun differentHeadingIsRejectedButAnotherListWithTheSameHeadingIsIndistinguishable() {
        assertEquals(Status.WAIT, observe(expanded.copy(scope = "generated images")).status)
        val otherList = Grid(heading, true, extra + old)
        assertEquals(observe(expanded), observe(otherList))
    }

    @Test fun incompleteOrUnidentifiedItemsAndMissingBusyTransitionStillBlockCandidates() {
        assertNull(evidence.baseline(initial.copy(complete = false)))
        assertEquals(Status.WAIT, observe(expanded.copy(complete = false)).status)
        assertEquals(Status.WAIT, observe(expanded.copy(assets = old + extra.dropLast(1) + null)).status)
        assertEquals(Status.WAIT, observe(expanded, sawBusy = false).status)
        assertEquals(Status.WAIT, observe(expanded, busy = true).status)
    }
}
