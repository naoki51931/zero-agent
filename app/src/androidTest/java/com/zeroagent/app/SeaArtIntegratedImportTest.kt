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
        var names = listOf<String>()
        var times = listOf<Long?>(201L)
        var failQuery = -1
        var queries = 0
        var creates = 0
        var writes = 0
        var failClose = false
        var loseOnCreate = false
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
                    addRow(arrayOf(if (i == 0) "source" else "duplicate", names.getOrElse(i) { "image.png" }, "image/png", time, bytes.size))
                }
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
            assertEquals("permission_needed", scan())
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
            assertEquals("permission_needed", scan())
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

    @Test fun suspectedRenameBlocksEvenWhenTheExactNameLaterStandsAlone() {
        val exact = "image.png"
        val renamed = "image (1).png"
        for (listing in listOf(listOf(renamed), listOf(exact, renamed), listOf(renamed, exact),
                listOf(renamed, "image(2).png"), listOf("IMAGE.PNG"), listOf("image.jpg"))) {
            with(Fixture()) {
                names = listing
                times = listing.map { 201L }
                assertEquals("ambiguous", scan())
                assertEquals(Policy.BLOCKED, state)
                assertTrue(proof.isEmpty())
                names = emptyList()
                times = listOf(201L)
                scan()
                scan(manual = request)
                assertEquals(Policy.BLOCKED, state)
                assertEquals(0, creates)
                assertEquals(0, writes)
                assertEquals("0", get("seaartImagesInRound"))
            }
        }
    }

    @Test fun staleOriginalAndFreshSiblingStayUnwrittenAcrossStop() {
        with(Fixture()) {
            names = listOf("image.png", "image (1).png")
            times = listOf(199L, 201L)
            assertEquals("ambiguous", scan())
            SeaArtDownloadImporter.stop(LocalSettings(context))
            times = listOf(201L)
            scan()
            scan(manual = request)
            assertEquals(0, creates)
            assertEquals(0, writes)
            assertEquals("0", get("seaartImagesInRound"))
        }
    }

    @Test fun explicitRecoveryCannotOverrideEvenAnOldRenameCandidate() {
        with(Fixture()) {
            failQuery = 2
            scan()
            val original = proof
            assertTrue(original.isNotEmpty())
            assertTrue(pick(tree))
            names = listOf("image.png", "image (1).png")
            times = listOf(201L, 199L)
            assertEquals("ambiguous", scan(original))
            assertEquals(Policy.BLOCKED, state)
            assertEquals(0, creates)
            assertEquals(0, writes)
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
                assertEquals(Guard.STARTED, scan())
                assertFalse(pick(tree))
                SeaArtDownloadImporter.stop(LocalSettings(context))
                scan(proof)
                scan(manual = request)
                assertEquals(Guard.INTERRUPTED, state)
                assertEquals(1, creates)
                assertEquals(if (duringCreate) 0 else 1, writes)
                assertEquals("0", get("seaartImagesInRound"))
            }
        }
    }
}
