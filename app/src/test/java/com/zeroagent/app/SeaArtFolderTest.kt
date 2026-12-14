package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtFolderTest {
    @Test fun distinguishGrants() {
        assertEquals(FolderAccess.UNSET, FolderAccess.classify("", false, false))
        assertEquals(FolderAccess.LOST, FolderAccess.classify("a", false, false))
        assertEquals(FolderAccess.LOST, FolderAccess.classify("a", false, true))
        assertEquals(FolderAccess.READ_ONLY, FolderAccess.classify("a", true, false))
        assertEquals(FolderAccess.READY, FolderAccess.classify("a", true, true))
    }

    @Test fun cancellationAndFailedGrantsNeverCommit() {
        var writes = 0
        var takes = 0
        fun choose(tree: String?, flags: Int = 3, grant: FolderAccess = FolderAccess.READY) =
            SeaArtFolder.select(tree, flags, "a", { takes++ }, { grant }, { writes++; true })
        assertFalse(choose(null))
        assertFalse(choose("b"))
        assertFalse(choose("a", 1))
        assertEquals(0, takes)
        assertFalse(choose("a", grant = FolderAccess.READ_ONLY))
        assertFalse(choose("a", grant = FolderAccess.LOST))
        assertFalse(SeaArtFolder.select("a", 3, "a", { throw SecurityException() },
            { FolderAccess.READY }, { writes++; true }))
        assertEquals(0, writes)
        assertTrue(choose("a"))
        assertEquals(1, writes)
    }

    @Test fun onlyOriginalUnreservedRequestMatches() {
        val fields = mutableMapOf(SeaArtFolder.KEY to "tree", "seaartPendingId" to "draft",
            "seaartPendingSince" to "100", "seaartSelectedAssetId" to "asset",
            "seaartExpectedDownloadName" to "asset.png", "seaartDownloadIntentAt" to "200")
        fun request() = SeaArtFolder.request { fields.getValue(it) }
        val recorded = request()
        assertTrue(SeaArtFolder.matches(request(), recorded, ""))
        assertFalse(SeaArtFolder.matches(request(), "", ""))
        assertFalse(SeaArtFolder.matches(request(), recorded, "asset"))
        for (key in fields.keys) {
            val original = fields.getValue(key)
            fields[key] = original + "2"
            assertFalse(SeaArtFolder.matches(request(), recorded, ""))
            fields[key] = original
        }
    }

    @Test fun recoveryRequiresManualScanAndCannotTriggerBrowserOrNextPaidSet() {
        assertFalse(SeaArtFolder.canScan(LOCAL_PENDING, manual = false))
        assertFalse(SeaArtFolder.canScan(LOCAL_PENDING, manual = true))
        assertTrue(SeaArtFolder.canScan(SeaArtImportPolicy.READY, manual = true))
        for (images in 1..4) {
            val next = SeaArtFolder.afterCopy(true, images, 0, 2)
            assertEquals(LOCAL_SAVED, next)
            assertFalse(SeaArtFolder.canScan(next, manual = true))
            assertFalse(SeaArtFolder.canScan(next, manual = false))
        }
        assertEquals("x_post_review_pending", SeaArtFolder.afterCopy(true, 4, 1, 2))
        assertEquals("awaiting_download", SeaArtFolder.afterCopy(false, 3, 0, 2))
        assertEquals("awaiting_generate", SeaArtFolder.afterCopy(false, 4, 0, 2))
    }
}
