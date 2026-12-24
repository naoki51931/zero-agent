package android.provider

import android.content.Resolver
import android.net.Uri
import java.io.File

object DocumentsContract {
    lateinit var folder: File
    object Document {
        const val COLUMN_DOCUMENT_ID = "id"
        const val COLUMN_DISPLAY_NAME = "name"
        const val COLUMN_MIME_TYPE = "mime"
        const val COLUMN_LAST_MODIFIED = "modified"
        const val COLUMN_SIZE = "size"
    }
    fun getTreeDocumentId(tree: Uri) = tree.path
    fun buildChildDocumentsUriUsingTree(tree: Uri, id: String) = tree
    fun buildDocumentUriUsingTree(tree: Uri, id: String) = Uri(id)
    fun createDocument(resolver: Resolver, root: Uri, mime: String, name: String): Uri {
        val file = File(folder, name)
        check(file.createNewFile())
        return Uri(file.absolutePath).also { resolver.docs[it] = file }
    }
    fun deleteDocument(resolver: Resolver, uri: Uri) = resolver.docs.remove(uri)?.delete()
}
