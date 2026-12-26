package com.zeroagent.app

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

lateinit var memory: Memory
val Context.contentResolver get() = memory
val Context.filesDir get() = memory.dir

class Memory(val dir: File) {
    val uri = Uri("tree")
    val isReadPermission = true
    val isWritePermission = true
    val persistedUriPermissions = listOf(this)
    var name = ""
    var modified = 0L
    var creates = 0
    var fail = false
    val copies = mutableMapOf<Uri, ByteArrayOutputStream>()
    fun payload() = "synthetic-$name".toByteArray()
    fun openInputStream(u: Uri) = (if (u.key == name) payload() else copies.getValue(u).toByteArray()).inputStream()
    fun openOutputStream(u: Uri, mode: String) = ByteArrayOutputStream().also { copies[u] = it }
    fun query(u: Uri, columns: Array<String>, a: String?, b: Array<String>?, c: String?) = Row(columns)
    inner class Row(val columns: Array<String>) : AutoCloseable {
        var pending = name.isNotEmpty()
        fun moveToNext() = pending.also { pending = false }
        fun getColumnIndexOrThrow(key: String) = columns.indexOf(key).also { check(it >= 0) }
        fun getString(i: Int) = if (columns[i] == "mime") "image/png" else name
        fun getLong(i: Int) = if (columns[i] == "time") modified else payload().size.toLong()
        fun isNull(i: Int) = false
        override fun close() {}
    }
}
