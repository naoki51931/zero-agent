package com.zeroagent.app

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Android preferences/Keystore are real; remote screen and buttons are strictly simulated. */
class SeaArtAndroidPersistenceTest {
    @Test fun reopenedGuardKeepsIntentAndOnlyFreshAssetMatchesDownload() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "seaart_android_test_${UUID.randomUUID()}_"
        val state = "seaartPendingState"
        val downloadTime = "downloadTime"
        val evidence = SeaArtGenerationEvidence
        fun reopen(): SeaArtIrreversibleStep {
            val prefs = LocalSettings(context)
            return SeaArtIrreversibleStep(
                { prefs.get(prefix + state) },
                { writes -> prefs.putAllDurably(*writes.map { (k, v) -> (prefix + k) to v }.toTypedArray()) },
                { prefs.put(prefix + state, it) }
            )
        }
        val prefs = LocalSettings(context)
        try {
            assertTrue(prefs.putAllDurably(prefix + state to "awaiting_generate"))
            var clicks = 0
            fun submit() = reopen().run(setOf("awaiting_generate"), "generation_submission_unknown", "awaiting_download") {
                assertEquals("generation_submission_unknown", LocalSettings(context).get(prefix + state))
                clicks++
                false
            }
            assertEquals(false, submit())
            assertNull(submit())

            val old = requireNotNull(evidence.assetFromLabel("Image https://seaart.ai/output/oldasset1.png"))
            val new = requireNotNull(evidence.assetFromLabel("Image https://seaart.ai/output/newasset2.png"))
            val before = requireNotNull(evidence.baseline(SeaArtGenerationEvidence.Grid("create", true, listOf(old))))
            val receipt = SeaArtGenerationEvidence.Receipt("list", "job")
            val batch = listOf(new) + (3..5).map { requireNotNull(evidence.asset("https://seaart.ai/output/newasset$it.png")) }
            val results = SeaArtGenerationEvidence.Grid("create", true, listOf(old) + batch, receipt.listId,
                SeaArtGenerationEvidence.JobResults(receipt, batch.map { it.id }.toSet()))
            fun candidate(sawBusy: Boolean) = evidence.uniqueDownloadCandidate(
                evidence.evaluate(before, "create", results, sawBusy, false, false, false, emptySet(), receipt), results
            )
            assertNull(candidate(false))
            assertEquals(new, candidate(true))

            // Independent fake download scenario, not a retry after unknown generation.
            assertTrue(prefs.putAllDurably(prefix + state to "awaiting_download_detail"))
            fun download() = reopen().run(setOf("awaiting_download_detail"), "download_intent_unknown",
                "download_requested", downloadTime to "100") {
                assertEquals("download_intent_unknown", LocalSettings(context).get(prefix + state))
                clicks++
                false
            }
            assertEquals(false, download())
            assertNull(download())
            assertEquals(2, clicks)
            val intended = LocalSettings(context).get(prefix + downloadTime).toLong()
            assertFalse(evidence.matchesDownload(new.fileName, old.fileName, intended, 101L))
            assertFalse(evidence.matchesDownload(new.fileName, new.fileName, intended, intended))
            assertTrue(evidence.matchesDownload(new.fileName, new.fileName, intended, 101L))
        } finally {
            prefs.putAllDurably(prefix + state to "", prefix + downloadTime to "")
        }
    }
}
