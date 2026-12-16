package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtGenerationJourneyTest {
    private val evidence = SeaArtGenerationEvidence
    private val old = asset("oldasset1")
    private val fresh = asset("freshasset2")
    private fun asset(name: String) =
        requireNotNull(evidence.assetFromLabel("Image https://seaart.ai/output/$name.png thumbnail"))
    private fun grid(vararg assets: SeaArtGenerationEvidence.Asset) =
        SeaArtGenerationEvidence.Grid("creation", true, assets.toList())

    private class Driver {
        var state = "awaiting_generate"
        var commits = true
        var clicks = 0
        val action = SeaArtIrreversibleStep({ state }, { pairs ->
            if (commits) state = pairs.toMap().getValue("seaartPendingState")
            commits
        }, { state = it })

        fun submit(ok: Boolean) = action.run(
            setOf("awaiting_generate"), "generation_submission_unknown", "awaiting_download"
        ) { assertEquals("generation_submission_unknown", state); clicks++; ok }

        fun download() = action.run(
            setOf("awaiting_download_detail"), "download_intent_unknown", "download_requested"
        ) { assertEquals("download_intent_unknown", state); clicks++; true }
    }

    @Test fun sharedFlowOnlySelectsFreshResultAndRequiresExactFileAfterDownloadIntent() {
        val driver = Driver()
        val before = requireNotNull(evidence.baseline(grid(old)))
        val current = grid(old, fresh)
        assertEquals(true, driver.submit(true))
        assertEquals("awaiting_download", driver.state)
        fun observed(sawBusy: Boolean, busy: Boolean) =
            evidence.evaluate(before, "creation", current, sawBusy, busy, false, false, emptySet())
        assertNull(evidence.uniqueDownloadCandidate(observed(false, false), current))
        assertNull(evidence.uniqueDownloadCandidate(observed(true, true), current))
        assertEquals(fresh, evidence.uniqueDownloadCandidate(observed(true, false), current))
        driver.state = "awaiting_download_detail"
        assertEquals(true, driver.download())
        assertFalse(evidence.matchesDownload(fresh.fileName, old.fileName, 100L, 101L))
        assertFalse(evidence.matchesDownload(fresh.fileName, fresh.fileName, 100L, 100L))
        assertTrue(evidence.matchesDownload(fresh.fileName, fresh.fileName, 100L, 101L))
        assertNull(driver.download())
        assertEquals(2, driver.clicks)
        val repeated = evidence.evaluate(before, "creation", current, true, false, false, false, setOf(fresh.id))
        assertNull(evidence.uniqueDownloadCandidate(repeated, current))
    }

    @Test fun uncertaintyAndPersistenceFailureDoNotDispatchAgain() {
        val driver = Driver()
        driver.commits = false
        assertNull(driver.submit(true))
        assertEquals(0, driver.clicks)
        driver.commits = true
        assertEquals(false, driver.submit(false))
        assertNull(driver.submit(true))
        assertEquals(1, driver.clicks)
        val before = requireNotNull(evidence.baseline(grid(old)))
        val failed = evidence.evaluate(before, "creation", grid(old), true, false, true, false, emptySet())
        val expired = evidence.evaluate(before, "creation", grid(old), true, false, false, true, emptySet())
        assertEquals(SeaArtGenerationEvidence.Status.FAILED, failed.status)
        assertEquals(SeaArtGenerationEvidence.Status.UNKNOWN, expired.status)
        assertTrue(failed.assets.isEmpty() && expired.assets.isEmpty())
    }

    @Test fun observationRejectsConflictingUrlsAndAmbiguousFilenames() {
        assertNull(evidence.assetFromLabel("https://seaart.ai/output/oldasset1.png https://seaart.ai/output/freshasset2.png"))
        val other = requireNotNull(evidence.assetFromLabel("https://seaart.ai/other/freshasset2.png"))
        val current = grid(old, fresh, other)
        val result = evidence.evaluate(setOf(old.id), "creation", current, true, false, false, false, emptySet())
        assertNull(evidence.uniqueDownloadCandidate(result, current))
    }

    @Test fun candidateUsesFirstUnambiguousFreshNameAndCountsDistinctIds() {
        val conflict = requireNotNull(evidence.asset("https://seaart.ai/other/freshasset2.png"))
        val next = asset("nextasset3")
        val last = asset("lastasset4")
        val before = requireNotNull(evidence.baseline(grid(old, conflict)))
        val current = grid(old, conflict, fresh, next, next, last)
        fun observe(expired: Boolean) = evidence.evaluate(
            before, current.scope, current, true, false, false, expired, emptySet()
        )

        val result = observe(false)
        assertEquals(listOf(fresh, next, last), result.assets)
        assertEquals(next, evidence.uniqueDownloadCandidate(result, current))
        assertNull(evidence.uniqueDownloadCandidate(result, null))
        val expired = observe(true)
        assertEquals(SeaArtGenerationEvidence.Status.UNKNOWN, expired.status)
        assertNull(evidence.uniqueDownloadCandidate(expired, current))
    }
}
