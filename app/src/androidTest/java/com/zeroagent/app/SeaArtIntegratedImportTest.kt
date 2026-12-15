package com.zeroagent.app

import android.content.ContextWrapper
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import com.zeroagent.app.SeaArtCopyGuard as Guard
import com.zeroagent.app.SeaArtImportPolicy as Policy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeaArtIntegratedImportTest {
    private class Fixture : SeaArtDocuments {
        val tree = "content://fixture.invalid/tree/root"
        private val source = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), "source")
        private val target = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), "target")
        private val namespace = UUID.randomUUID().toString()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getApplicationContext() = this
            override fun getFilesDir() = File(baseContext.cacheDir, namespace)
            override fun getSharedPreferences(name: String, mode: Int) =
                baseContext.getSharedPreferences(namespace + name, mode)
        }
        private val id = CharacterDraftStore(context).add(JSONObject())
        private val initial = mapOf(SeaArtFolder.KEY to tree, "seaartPendingId" to id,
            "seaartPendingSince" to "100", "seaartSelectedAssetId" to "asset",
            "seaartExpectedDownloadName" to "image.png", "seaartDownloadIntentAt" to "200",
            "seaartRequestedAssetIds" to "asset", "seaartRepeatTotal" to "1",
            "seaartRepeatCompleted" to "0", "seaartImagesInRound" to "0",
            "seaartPendingState" to Guard.REQUEST)
        val request = SeaArtFolder.request { initial.getValue(it) }
        init {
            check(LocalSettings(context).putAllDurably(*initial.toList().toTypedArray(), Policy.RECORD to request))
        }
        fun get(key: String) = LocalSettings(context).get(key)
        val state get() = get("seaartPendingState")
        val proof get() = get("seaartCopyProof")
        var grant = FolderAccess.READY
        var times = listOf<Long?>(201L)
        var failQuery = -1
        var queries = 0
        var creates = 0
        var writes = 0
        var failClose = false
        var loseOnCreate = false
        var numberedSibling = false
        var existing = false
        var name = ""
        var bytes = ByteArrayOutputStream().also {
            check(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it))
        }.toByteArray()
        val saved = object : ByteArrayOutputStream() {
            override fun close() {
                if (failClose) throw IOException()
            }
        }
        override fun access(tree: String) = grant
        override fun query(children: Uri, columns: Array<String>): MatrixCursor {
            if (++queries == failQuery) throw SecurityException()
            return MatrixCursor(columns).apply {
                times.forEachIndexed { i, time ->
                    addRow(arrayOf(if (i == 0) "source" else "duplicate", "image.png", "image/png", time, bytes.size))
                }
                if (numberedSibling) addRow(arrayOf("other", "image (1).png", "image/png", 199L, 800))
                if (existing) addRow(arrayOf("old", "post_seaart_${id}_1_200.png", "image/png", 202, 90))
                if (name.isNotEmpty()) addRow(arrayOf("target", name, "image/png", 202, saved.size()))
            }
        }
        override fun input(uri: Uri) = when (uri) {
            source -> bytes.inputStream()
            target -> saved.toByteArray().inputStream()
            else -> error("unknown document")
        }
        override fun create(parent: Uri, mime: String, name: String): Uri {
            creates++
            this.name = name
            if (loseOnCreate) throw SecurityException()
            return target
        }
        override fun output(uri: Uri): ByteArrayOutputStream {
            writes++
            check(uri == target)
            return saved
        }
        fun scan(choice: String? = null, manual: String? = null) = runBlocking {
            SeaArtDownloadImporter.scanWith(context, this@Fixture, choice, manual).status
        }
        fun pick(uri: String?) = SeaArtFolder.select(uri, SeaArtFolder.RW, tree, {}, { grant }) {
            val next = Policy.selected(state, proof, get("seaartImportReservation")) ?: return@select false
            LocalSettings(context).putAllDurably("seaartPendingState" to next)
        }
    }

    @Test fun revokedCancelledReopenedAndManuallyImportedOnlyOnce() {
        with(Fixture()) {
            grant = FolderAccess.LOST
            assertEquals("permission_needed", scan(manual = request))
            grant = FolderAccess.READY
            assertFalse(pick(null))
            assertFalse(pick(tree + "other"))
            scan(manual = request)
            assertEquals(LOCAL_PENDING, state)
            assertTrue(pick(tree))
            scan()
            assertEquals(0, creates)
            assertEquals("image_saved", scan(manual = request))
            scan(manual = request)
            assertEquals(1, writes)
            assertArrayEquals(bytes, saved.toByteArray())
            assertEquals(Guard.LOCAL, state)
            assertEquals("1", get("seaartImagesInRound"))
        }
    }

    @Test fun lossAfterVerificationKeepsProofAndRequiresSpecificRecovery() {
        with(Fixture()) {
            failQuery = 2
            assertEquals("permission_needed", scan(manual = request))
            val original = proof
            assertTrue(original.isNotEmpty())
            assertEquals(Policy.RESELECT_PROOF, state)
            assertFalse(pick(null))
            scan(original)
            assertTrue(pick(tree))
            scan(manual = request)
            scan("wrong")
            assertEquals(0, creates)
            assertEquals("image_saved", scan(original))
            scan(original)
            assertEquals(1, creates)
            assertEquals(Guard.LOCAL, state)
        }
    }

    @Test fun ambiguityAndMissingTimeAfterReselectionBlockEvenAfterRowsChange() {
        for (bad in listOf(listOf<Long?>(null), listOf(null, 201L), listOf(201L, 202L))) {
            with(Fixture()) {
                failQuery = 2
                scan()
                assertTrue(pick(tree))
                times = bad
                assertEquals(if (bad.size == 1) "missing_timestamp" else "ambiguous", scan(proof))
                times = listOf(201L)
                scan(proof)
                assertEquals(Policy.BLOCKED, state)
                assertEquals(0, creates)
            }
        }
    }

    @Test fun existingAndChangedSourceAreNeverWritten() {
        with(Fixture()) {
            existing = true
            scan()
            assertEquals(0, creates)
        }
        with(Fixture()) {
            failQuery = 2
            scan()
            assertTrue(pick(tree))
            bytes = bytes + 1.toByte()
            scan(proof)
            assertEquals(0, creates)
        }
    }

    @Test fun creationOrCloseUncertaintySurvivesGrantReturnAndStop() {
        for (duringCreate in listOf(true, false)) {
            with(Fixture()) {
                loseOnCreate = duringCreate
                failClose = !duringCreate
                assertEquals(Guard.STARTED, scan(manual = request))
                assertFalse(pick(tree))
                SeaArtDownloadImporter.stop(LocalSettings(context))
                scan(proof)
                scan(manual = request)
                assertEquals(Guard.INTERRUPTED, state)
                assertTrue(manualImportHandoff(scan(manual = request)).contains("再コピーはせず"))
                assertEquals(1, creates)
                assertEquals(if (duringCreate) 0 else 1, writes)
                assertEquals("0", get("seaartImagesInRound"))
            }
        }
    }

    private fun checkHeld(status: String, vararg rows: Pair<String, Long?>) {
        val fixture = Fixture()
        var queries = 0
        val listing = object : SeaArtDocuments {
            override fun access(tree: String) = FolderAccess.READY
            override fun query(children: Uri, columns: Array<String>): MatrixCursor {
                queries++
                return MatrixCursor(columns).apply {
                    rows.forEachIndexed { index, (name, time) ->
                        addRow(arrayOf("doc-$index", name, "image/png", time, 800))
                    }
                }
            }
            // AssertionError escapes the importer's Exception handler.
            override fun input(uri: Uri): Nothing = throw AssertionError("unexpected read")
            override fun create(parent: Uri, mime: String, name: String): Nothing =
                throw AssertionError("unexpected create")
            override fun output(uri: Uri): Nothing = throw AssertionError("unexpected write")
        }
        val result = runBlocking {
            SeaArtDownloadImporter.scanWith(fixture.context, listing, manualRequest = fixture.request)
        }
        assertEquals(status, result.status)
        if (status == "ambiguous") {
            assertEquals("copy_failed", fixture.scan(manual = fixture.request))
            assertEquals(0, fixture.queries)
            assertEquals(0, fixture.creates)
            assertEquals(0, fixture.writes)
        }
        assertEquals(1, queries)
        assertEquals(if (status == "not_found") Guard.REQUEST else Policy.BLOCKED, fixture.state)
        assertEquals(fixture.request, fixture.get(Policy.RECORD))
        assertEquals("0", fixture.get("seaartImagesInRound"))
        for (key in listOf("ImportedNames", "PostCopyUris", "ImportReservation", "CopyProof", "XHandoffReady"))
            assertEquals(key, "", fixture.get("seaart$key"))
    }

    @Test fun staleOriginalAndFreshNumberedDownloadInEitherOrder() {
        val old = "image.png" to 199L
        val numbered = "image (1).png" to 201L
        checkHeld("copy_failed", old, numbered)
        checkHeld("copy_failed", numbered, old)
    }

    @Test fun renamedOnlyCannotIdentifyTheRequestedAsset() {
        checkHeld("not_found", "image (1).png" to 201L)
        checkHeld("not_found", "other.png" to 201L)
    }

    @Test fun duplicateOriginalsAndUndatedRowsWithRenames() {
        val numbered = "image (1).png" to 201L
        checkHeld("ambiguous", "image.png" to 199L, numbered, "image.png" to 202L)
        checkHeld("missing_timestamp", numbered, "image.png" to null)
        checkHeld("not_found", "image (1).png" to null)
    }

    @Test fun refreshedOriginalAndNumberedSiblingBlockBeforeInput() {
        val original = "image.png" to 202L
        val numbered = "image (1).png" to 201L
        checkHeld("ambiguous", numbered, original)
        checkHeld("ambiguous", original, numbered)
        checkHeld("ambiguous", original, "image(2).png" to null)
        checkHeld("ambiguous", "image（1）.png" to 199L, original)
        MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE)).use { rows ->
            rows.addRow(arrayOf("new", "image (1).png", "image/png", 201L, 800))
            rows.addRow(arrayOf("old", "image.png", "image/png", 202L, 800))
            val selected = SeaArtDownloadRows.select(rows, "image.png", 200L, emptySet(), 203L)
            assertEquals("ambiguous", selected.status)
            assertNull(selected.documentId)
        }
    }

    @Test fun otherJobAndReservationsStopBeforeListing() {
        with(Fixture()) {
            assertEquals("copy_failed", scan(manual = request + "-other"))
            assertEquals(0, queries)
            assertEquals(Guard.REQUEST, state)
            assertTrue(LocalSettings(context).putAllDurably("seaartImportReservation" to "prior"))
            assertEquals(Guard.STARTED, scan(manual = request))
            assertEquals("prior", get("seaartImportReservation"))
            assertEquals(0, queries)
            assertEquals(0, creates)
            assertEquals(0, writes)
        }
    }

    @Test fun recoveryProofCannotOverrideSiblingInOriginalTree() {
        with(Fixture()) {
            failQuery = 2
            assertEquals("permission_needed", scan())
            val token = proof
            assertTrue(token.isNotEmpty())
            assertFalse(pick(tree + "other"))
            assertTrue(pick(tree))
            numberedSibling = true
            assertEquals("ambiguous", scan(token))
            numberedSibling = false
            assertEquals("copy_failed", scan(token))
            assertEquals(Policy.BLOCKED, state)
            assertEquals(0, creates)
            assertEquals(0, writes)
            assertEquals("0", get("seaartImagesInRound"))
        }
    }
}
