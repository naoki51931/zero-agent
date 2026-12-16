package com.zeroagent.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtImportObservationTest {
    @Test fun scanStopsBeforeStorageAndPreservesCheckpoint() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "e11-" + UUID.randomUUID()
        // EncryptedSharedPreferences also opens its keysets through applicationContext.
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences(file, mode)
        }
        val state = "seaartPendingState"
        val time = "seaartDownloadIntentAt"
        val requested = "seaartRequestedAssetIds"
        val reservation = "seaartImportReservation"
        val asset = "asset0001"
        val pending = mapOf(
            state to "download_requested", "seaartPendingId" to "fixture",
            time to "100", "seaartSelectedAssetId" to asset,
            "seaartExpectedDownloadName" to "fixture.png", requested to asset,
            reservation to "", "seaartDownloadTree" to "", "seaartImagesInRound" to "3"
        )
        try {
            val settings = LocalSettings(isolated)
            val raw = target.getSharedPreferences(file, Context.MODE_PRIVATE)
            fun observe(expected: String, vararg changes: Pair<String, String>) {
                check(settings.putAllDurably(*(pending + changes.toMap()).toList().toTypedArray()))
                val before = raw.all.toMap()
                check(before.isNotEmpty())
                repeat(2) {
                    assertEquals(expected, runBlocking { SeaArtDownloadImporter.scan(isolated).status })
                    assertEquals(before, raw.all)
                }
            }
            // Even stale, otherwise matching download fields must not override the phase.
            observe("not_pending", state to "generation_submission_unknown")
            observe("not_pending", state to "generation_result_unknown")
            observe("not_pending", state to "download_intent_unknown")
            observe("not_pending", time to "broken")
            observe("not_pending", requested to "asset00010")
            observe("not_pending", "seaartPendingId" to "")
            observe("copy_outcome_unknown", reservation to asset)
            // No directory URI: reaching the permission check proves only entry eligibility.
            observe("permission_needed")
        } finally {
            target.deleteSharedPreferences(file)
        }
    }
}
