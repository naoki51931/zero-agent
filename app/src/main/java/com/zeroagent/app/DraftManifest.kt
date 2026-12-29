package com.zeroagent.app

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONTokener

internal class DraftManifest(private val file: File) {
    class Unavailable : IOException("保存済み生成案を読み取れません。既存データを保護するため更新を停止しました")
    companion object { private val lock = Any() }

    fun read(): JSONArray = locked { it }
    fun <T> locked(block: (JSONArray) -> T): T = synchronized(lock) {
        val source = try {
            Files.readAllBytes(file.toPath()).toString(Charsets.UTF_8)
        } catch (_: NoSuchFileException) {
            return@synchronized block(JSONArray())
        } catch (_: IOException) {
            throw Unavailable()
        } catch (_: SecurityException) {
            throw Unavailable()
        }
        val rows = try {
            val tokener = JSONTokener(source)
            val array = tokener.nextValue() as? JSONArray ?: throw Unavailable()
            if (tokener.nextClean() != '\u0000' || (0 until array.length()).any { array.optJSONObject(it) == null })
                throw Unavailable()
            array
        } catch (_: JSONException) {
            throw Unavailable()
        }
        block(rows)
    }

    /** Call only while holding locked; refuse non-atomic fallback. */
    fun write(rows: JSONArray) {
        val temp = File.createTempFile("drafts.", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { it.write(rows.toString(2).toByteArray(Charsets.UTF_8)); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
