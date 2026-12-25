package com.zeroagent.app

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SeaArtFolderPersistenceTest {
    @Test fun missingGrantAndSimulatedReselectionKeepRequestAndReservationAcrossReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "folder_test_${UUID.randomUUID()}_"
        val tree = "content://invalid.example.$prefix/tree/test"
        assertEquals(FolderAccess.UNSET, SeaArtFolder.access(context, ""))
        // No provider is queried. The fictitious tree cannot have a persisted grant.
        assertEquals(FolderAccess.LOST, SeaArtFolder.access(context, tree))

        val initial = mapOf(SeaArtFolder.KEY to tree, "seaartPendingId" to "draft",
            "seaartPendingSince" to "100", "seaartSelectedAssetId" to "asset",
            "seaartExpectedDownloadName" to "asset.png", "seaartDownloadIntentAt" to "200")
        val prefs = LocalSettings(context)
        fun request(): String {
            val reopened = LocalSettings(context)
            return SeaArtFolder.request { reopened.get(prefix + it) }
        }
        val reservation = prefix + "reservation"
        val record = prefix + "record"
        try {
            assertTrue(prefs.putAllDurably(*initial.map { (key, value) -> prefix + key to value }.toTypedArray()))
            assertTrue(prefs.putAllDurably(record to request()))
            fun pick(uri: String?, access: FolderAccess) =
                SeaArtFolder.select(uri, SeaArtFolder.RW, tree, {}, { access }, {
                    prefs.putAllDurably(prefix + SeaArtFolder.KEY to requireNotNull(uri))
                })
            assertFalse(pick(null, FolderAccess.READY))
            assertFalse(pick(tree + "other", FolderAccess.READY))
            assertFalse(pick(tree, FolderAccess.READ_ONLY))
            assertEquals(tree, LocalSettings(context).get(prefix + SeaArtFolder.KEY))
            assertTrue(pick(tree, FolderAccess.READY))
            fun eligible(): Boolean {
                val reopened = LocalSettings(context)
                return SeaArtFolder.matches(request(), reopened.get(record), reopened.get(reservation))
            }
            assertTrue(eligible())
            assertTrue(prefs.putAllDurably(reservation to "asset"))
            assertTrue(pick(tree, FolderAccess.READY))
            assertFalse(eligible())
        } finally {
            prefs.putAllDurably(record to "", reservation to "",
                *initial.keys.map { prefix + it to "" }.toTypedArray())
        }
    }
}
