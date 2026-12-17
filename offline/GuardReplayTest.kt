package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class GuardReplayTest {
    @Test fun replay() {
        val count = "seaartImagesInRound"
        val reservation = "seaartImportReservation"
        val ids = (1..4).map { checkNotNull(SeaArtGenerationEvidence.asset("https://seaart.ai/synthetic/unique_$it.png")).id }
        val p = mutableMapOf("seaartPendingId" to "draft", "seaartPendingState" to "download_requested",
            "seaartDownloadIntentAt" to "1", "seaartDownloadTree" to "fixture")
        fun request(i: Int) {
            p["seaartExpectedDownloadName"] = "unique_${i+1}.png"
            p["seaartSelectedAssetId"] = ids[i]
            p["seaartRequestedAssetIds"] = ids.take(i+1).joinToString(",")
            p[reservation] = ""
        }
        fun read() = SeaArtImportRecord.read(p.toMap()::get)
        fun reject() = assertEquals("copy_outcome_unknown", read().refusal())
        request(0)
        reject()
        for (v in listOf("", "00", "1", "-1", "4", "bad")) {
            p[count] = v
            reject()
        }
        SeaArtImportRecord.resetRound { k, v -> p[k] = v }
        p.remove(reservation)
        reject()
        for (i in ids.indices) {
            request(i)
            val r = read()
            assertNull(r.refusal())
            p[reservation] = ids[i]
            repeat(2) { reject() }
            assertEquals(i+1, r.recordSavedImage(p::get) { k, v -> p[k] = v })
            assertEquals(((i+1)%4).toString(), p[count])
            assertNull(r.recordSavedImage(p::get) { _, _ -> fail() })
            request(i)
            reject()
        }
    }
}
