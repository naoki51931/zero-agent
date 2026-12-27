package android.provider

import android.net.Uri
import com.zeroagent.app.Memory

object DocumentsContract {
    object Document {
        const val COLUMN_DOCUMENT_ID = "id"
        const val COLUMN_DISPLAY_NAME = "name"
        const val COLUMN_MIME_TYPE = "mime"
        const val COLUMN_LAST_MODIFIED = "time"
        const val COLUMN_SIZE = "size"
    }
    fun getTreeDocumentId(tree: Uri) = tree.key
    fun buildChildDocumentsUriUsingTree(tree: Uri, id: String) = tree
    fun buildDocumentUriUsingTree(tree: Uri, id: String?) = Uri(requireNotNull(id))
    fun createDocument(r: Memory, parent: Uri, mime: String, name: String): Uri? {
        r.creates++
        return if (r.fail) null else Uri(name)
    }
    fun deleteDocument(r: Memory, uri: Uri): Boolean = error("unexpected cleanup")
}
