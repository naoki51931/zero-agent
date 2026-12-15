package com.zeroagent.app

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream
import java.io.OutputStream

/** Only the SAF boundary is replaced in instrumentation tests. */
internal interface SeaArtDocuments {
    fun access(tree: String): FolderAccess
    fun query(children: Uri, columns: Array<String>): Cursor?
    fun input(uri: Uri): InputStream?
    fun create(parent: Uri, mime: String, name: String): Uri?
    fun output(uri: Uri): OutputStream?
}

internal class AndroidSeaArtDocuments(private val context: Context) : SeaArtDocuments {
    private val resolver = context.contentResolver
    override fun access(tree: String) = SeaArtFolder.access(context, tree)
    override fun query(children: Uri, columns: Array<String>) =
        resolver.query(children, columns, null, null, null)
    override fun input(uri: Uri) = resolver.openInputStream(uri)
    override fun create(parent: Uri, mime: String, name: String) =
        DocumentsContract.createDocument(resolver, parent, mime, name)
    override fun output(uri: Uri) = resolver.openOutputStream(uri, "w")
}
