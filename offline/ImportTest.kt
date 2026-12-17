package com.zeroagent.app

import android.content.Intent
import android.graphics.Bitmap
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test

class ImportTest {
    @Test fun four() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val c = inst.targetContext
        check(c.packageName == "com.zeroagent.offlinesaf")
        val root = File(c.cacheDir, "fixtures")
        check(root.mkdir())
        val draft = File(c.filesDir, "character_drafts")
        check(!draft.exists())
        val tree = DocumentsContract.buildTreeDocumentUri("com.zeroagent.offlinesaf.docs", "root")
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val settings = LocalSettings(c)
        val store = CharacterDraftStore(c)
        val id = store.add(JSONObject())
        val bytes = (1..4).map { i ->
            val b = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            b.eraseColor(android.graphics.Color.rgb(50*i, 255-40*i, 30*i))
            ByteArrayOutputStream().also { check(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        }
        check(bytes.map { it.toList() }.distinct().size == 4)
        val now = System.currentTimeMillis()
        val inputs = bytes.mapIndexed { i, data ->
            File(root, "unique_${i+1}.png").apply {
                writeBytes(data)
                check(setLastModified(now - 2000))
            }
        }
        val ids = inputs.map { checkNotNull(SeaArtGenerationEvidence.asset("https://seaart.ai/synthetic/${it.name}")).id }
        val count = "seaartImagesInRound"
        val reservation = "seaartImportReservation"
        fun prepare(i: Int, since: Long) {
            check(settings.putAllDurably("seaartPendingId" to id, "seaartDownloadTree" to tree.toString(),
                "seaartPendingState" to "download_requested", "seaartDownloadIntentAt" to since.toString(),
                "seaartExpectedDownloadName" to inputs[i].name, "seaartSelectedAssetId" to ids[i],
                "seaartRequestedAssetIds" to ids.take(i+1).joinToString(","),
                reservation to "", "seaartRepeatTotal" to "1"))
        }
        suspend fun verify(expected: String, n: Int, state: String, raw: String? = (n % 4).toString()) {
            val result = SeaArtDownloadImporter.scan(c)
            check(result.status == expected) { "expected $expected, got $result" }
            val s = LocalSettings(c)
            check(s.get("seaartPendingState") == state)
            check(s.readString(count) == raw)
            check(s.get("seaartRepeatCompleted", "0").toInt() == n / 4)
            check(s.get("seaartXHandoffReady") == if (n == 4) id else "")
            val copies = root.listFiles()!!.filter { it.name.startsWith("post_seaart_") }
            val files = draft.listFiles()!!.filter { it.extension == "img" }
            val paths = store.list().getJSONObject(0).optJSONArray("image_paths")
            check(TestDocuments.creates.get() == n)
            check(copies.size == n && files.size == n && (paths?.length() ?: 0) == n)
            inputs.forEachIndexed { i, f -> check(f.readBytes().contentEquals(bytes[i])) }
            for (i in 0 until n) {
                check(copies.count { it.readBytes().contentEquals(bytes[i]) } == 1)
                val file = File(paths!!.getString(i))
                check(file in files && file.readBytes().contentEquals(bytes[i]))
            }
            inst.sendStatus(2, android.os.Bundle().apply {
                putString("stream", "$expected $state copies=$n drafts=$n bytes=OK\n")
            })
        }
        c.grantUriPermission(c.packageName, tree, rw or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        c.contentResolver.takePersistableUriPermission(tree, rw)
        try {
            prepare(0, now - 5000)
            // No count has ever been written on this fresh installation.
            verify("copy_outcome_unknown", 0, "download_requested", null)
            SeaArtImportRecord.resetRound(settings::put)
            prepare(0, now)
            verify("not_found", 0, "download_requested")
            prepare(0, now - 5000)
            for (bad in listOf("", "00", "-1", "1", "4", "bad")) {
                check(settings.putAllDurably(count to bad))
                verify("copy_outcome_unknown", 0, "download_requested", bad)
            }
            SeaArtImportRecord.resetRound(settings::put)
            for (reserved in ids.take(2)) {
                check(settings.putAllDurably(reservation to reserved))
                repeat(2) { verify("copy_outcome_unknown", 0, "download_requested") }
            }
            for (i in 0..3) {
                prepare(i, now - 5000)
                val state = if (i == 3) "x_post_review_pending" else "awaiting_download"
                verify(if (i == 3) "imported" else "image_saved", i+1, state)
                verify("not_pending", i+1, state)
                prepare(i, now - 5000)
                verify("copy_outcome_unknown", i+1, "download_requested")
                if (i == 1) {
                    prepare(2, now - 5000)
                    check(settings.putAllDurably("seaartExpectedDownloadName" to inputs[0].name))
                    verify("not_found", 2, "download_requested")
                }
            }
        } finally {
            c.contentResolver.releasePersistableUriPermission(tree, rw)
            c.revokeUriPermission(tree, rw)
        }
    }
}
