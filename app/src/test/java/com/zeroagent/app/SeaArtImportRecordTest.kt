package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtImportRecordTest {
    private val prefs = mutableMapOf<String, String>()
    private fun put(key: String, value: String) { prefs[key] = value }
    private val countKey = "seaartImagesInRound"
    private var checks = 0

    // Parse synthetic labels locally using the same identity function as the flow.
    private fun image(n: Int) = checkNotNull(SeaArtGenerationEvidence.assetFromLabel(
        "https://seaart.ai/synthetic/result_0$n.png"
    ))

    private fun request(index: Int = 1, first: Int = 1) {
        val asset = image(index)
        put("seaartPendingId", "draft")
        put("seaartPendingState", "download_requested")
        put("seaartDownloadIntentAt", "100")
        put("seaartExpectedDownloadName", asset.fileName)
        put("seaartSelectedAssetId", asset.id)
        put("seaartRequestedAssetIds", (first..index).joinToString(",") { image(it).id })
        put("seaartImportReservation", "")
        put("seaartDownloadTree", "synthetic-folder")
    }

    private fun read() = SeaArtImportRecord.read(prefs.toMap()::get)

    // Replace SAF with a synthetic local file listing, never copy a file.
    private fun scan(file: String = image(1).fileName): String? {
        val record = read()
        record.refusal()?.let { return it }
        checks++
        return if (SeaArtGenerationEvidence.matchesDownload(record.expectedName, file, record.since, 101L))
            null else "not_found"
    }

    @Test fun cleanInstallStartsThroughProductionReset() {
        assertTrue(prefs.isEmpty())
        SeaArtImportRecord.resetRound(::put)
        request()
        assertEquals("0", prefs[countKey])
        assertNull(scan())
        assertEquals(1, checks)
    }

    @Test fun existingInstallNewStartReplacesOldCount() {
        put(countKey, "3")
        SeaArtImportRecord.resetRound(::put)
        request()
        assertNull(scan())
    }

    @Test fun missingCountOnRestoredRequestIsNotProofOfFirstImage() {
        request()
        assertNull(read().rawCount)
        assertEquals("copy_outcome_unknown", scan())
        assertFalse(prefs.containsKey(countKey))
        assertEquals(0, checks)
    }

    @Test fun malformedValuesAreNeverDefaulted() {
        request()
        for (value in listOf("", "bad", "-1", "+0", "00", "4", " 0")) {
            put(countKey, value)
            assertEquals(value, read().rawCount)
            assertEquals("copy_outcome_unknown", scan())
        }
        assertEquals(0, checks)
    }

    @Test fun fourthConfirmedSaveResetsSecondSet() {
        SeaArtImportRecord.resetRound(::put)
        for (i in 1..4) {
            request(i)
            assertNull(scan(image(i).fileName))
            // Simulate confirmation only after matching. No SAF writes.
            assertEquals(i, read().recordSavedImage(prefs::get, ::put))
        }
        assertEquals("0", prefs[countKey])
        request(5, first = 5)
        assertNull(scan(image(5).fileName))
        assertEquals(5, checks)
    }

    @Test fun changedCountCannotBeOverwrittenByOldSnapshot() {
        SeaArtImportRecord.resetRound(::put)
        request()
        val record = read()
        assertNull(record.refusal())
        prefs.remove(countKey)
        assertNull(record.recordSavedImage(prefs::get, ::put))
        assertFalse(prefs.containsKey(countKey))
    }

    @Test fun manualRecheckAfterPermissionAndFileWait() {
        SeaArtImportRecord.resetRound(::put)
        request()
        prefs.remove("seaartDownloadTree")
        assertEquals("permission_needed", scan())
        put("seaartDownloadTree", "synthetic-folder")
        assertEquals("not_found", scan("unrelated.png"))
        assertNull(scan())
        assertEquals(2, checks)
    }

    @Test fun sameReservationAfterReloadBlocksManualCheck() {
        SeaArtImportRecord.resetRound(::put)
        request()
        val id = image(1).id
        assertTrue(id.matches(Regex("[a-f0-9]{64}")))
        put("seaartImportReservation", id)
        repeat(2) { assertEquals("copy_outcome_unknown", scan()) }
        assertEquals(0, checks)
    }

    @Test fun missingReservationIsNotExplicitClear() {
        SeaArtImportRecord.resetRound(::put)
        request()
        prefs.remove("seaartImportReservation")
        assertEquals("copy_outcome_unknown", scan())
        assertEquals(0, checks)
    }

    @Test fun unknownOutcomeStillStopsWithInitializedCount() {
        SeaArtImportRecord.resetRound(::put)
        request()
        put("seaartPendingState", "download_intent_unknown")
        assertEquals("not_pending", scan())
        assertEquals(0, checks)
    }
}
