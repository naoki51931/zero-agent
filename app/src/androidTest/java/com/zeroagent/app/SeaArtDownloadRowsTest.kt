package com.zeroagent.app

import android.database.MatrixCursor
import android.provider.DocumentsContract.Document
import org.junit.Assert.*
import org.junit.Test

class SeaArtDownloadRowsTest {
    private val asset = requireNotNull(SeaArtGenerationEvidence.asset("https://seaart.ai/output/newasset2.png"))

    private fun select(vararg times: Long?, column: Boolean = true, used: Set<String> = emptySet(),
                       expected: String = asset.fileName, size: Long = 800) =
        MatrixCursor(listOfNotNull(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED.takeIf { column }).toTypedArray()).use { rows ->
            times.forEachIndexed { index, time ->
                val row = rows.newRow().add("local-$index").add(asset.fileName).add("image/png").add(size)
                if (column) row.add(time)
            }
            SeaArtDownloadRows.select(rows, expected, 100, used, 200)
        }

    @Test fun exactFreshFileOnly() {
        assertEquals("local-0", select(101).documentId)
        assertNull(select(100).documentId)
        assertNull(select(60201).documentId)
        assertNull(select(101, expected = "").documentId)
        assertNull(select(null, expected = "").documentId)
        assertNull(select(null, used = setOf(asset.fileName)).documentId)
        assertNull(select(101, expected = "renamed1.png").documentId)
        assertNull(select(101, size = 7).documentId)
        assertNull(select(101, used = setOf(asset.fileName)).documentId)
    }

    @Test fun evenKnownAssetAndSingleNewDocumentDoNotProveOrigin() {
        for (match in listOf(select(null), select(0), select(null, column = false))) {
            assertEquals("missing_timestamp", match.status)
            assertNull(match.documentId)
        }
    }

    @Test fun conflictingRowsNeverSelectOne() {
        for (match in listOf(select(null, 101), select(101, null), select(99, 101), select(101, 102))) {
            assertEquals("ambiguous", match.status)
            assertNull(match.documentId)
        }
    }
}
