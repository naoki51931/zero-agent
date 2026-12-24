package android.content

import android.net.Uri
import java.io.File

open class Context(val filesDir: File) {
    val values = mutableMapOf<String, String>()
    val contentResolver = Resolver()
}

class Resolver {
    data class Grant(val uri: Uri, val isReadPermission: Boolean, val isWritePermission: Boolean)
    val persistedUriPermissions = listOf(Grant(Uri("tree"), true, true))
    val docs = mutableMapOf<Uri, File>()
    val rows = mutableListOf<List<Any>>()
    fun add(file: File, name: String, modified: Long) {
        val id = file.absolutePath
        docs[Uri(id)] = file
        rows.add(listOf(id, name, "image/png", modified, file.length()))
    }
    fun query(uri: Uri, columns: Array<String>, a: Any?, b: Any?, c: Any?) = Cursor(columns, rows)
    fun openInputStream(uri: Uri) = docs[uri]?.inputStream()
    fun openOutputStream(uri: Uri, mode: String) = docs[uri]?.outputStream()
}

class Cursor(val columns: Array<String>, val rows: List<List<Any>>) : AutoCloseable {
    private var index = -1
    fun moveToNext() = ++index < rows.size
    fun getColumnIndexOrThrow(name: String) = columns.indexOf(name).also { check(it >= 0) }
    fun getString(i: Int) = rows[index][i] as String
    fun getLong(i: Int) = rows[index][i] as Long
    fun isNull(i: Int) = false
    override fun close() {}
}
