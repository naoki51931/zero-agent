package com.zeroagent.app

import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document as D
import android.provider.DocumentsProvider
import java.io.File

class TestDocuments : DocumentsProvider() {
    companion object { val creates = java.util.concurrent.atomic.AtomicInteger() }
    private val root get() = File(requireNotNull(context).cacheDir, "fixtures")
    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?) = MatrixCursor(projection ?: arrayOf("root_id"))
    private fun doc(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9_-]+[.]png")))
        return File(root, id)
    }
    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        parentDocumentId == "root" && doc(documentId).isFile
    private fun rows(p: Array<out String>?, files: List<File>) =
        MatrixCursor(p ?: arrayOf(D.COLUMN_DOCUMENT_ID)).apply {
            files.forEach { f ->
                val row = newRow()
                columnNames.forEach { key -> row.add(when (key) {
                    D.COLUMN_DOCUMENT_ID -> if (f == root) "root" else f.name
                    D.COLUMN_DISPLAY_NAME -> f.name
                    D.COLUMN_SIZE -> f.length()
                    D.COLUMN_LAST_MODIFIED -> f.lastModified()
                    D.COLUMN_MIME_TYPE -> if (f == root) D.MIME_TYPE_DIR else "image/png"
                    D.COLUMN_FLAGS -> if (f == root) D.FLAG_DIR_SUPPORTS_CREATE else D.FLAG_SUPPORTS_WRITE
                    else -> null
                }) }
            }
        }
    override fun queryDocument(id: String, p: Array<out String>?) =
        rows(p, listOf(if (id == "root") root else doc(id)))
    override fun queryChildDocuments(id: String, p: Array<out String>?, sort: String?): MatrixCursor {
        require(id == "root")
        return rows(p, root.listFiles()!!.toList())
    }
    override fun createDocument(parent: String, mime: String, name: String): String {
        require(parent == "root" && mime == "image/png" && name.startsWith("post_seaart_"))
        creates.incrementAndGet()
        check(doc(name).createNewFile())
        return name
    }
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        require(mode == "r" || (mode == "w" && id.startsWith("post_seaart_")))
        return ParcelFileDescriptor.open(doc(id), ParcelFileDescriptor.parseMode(mode))
    }
}
