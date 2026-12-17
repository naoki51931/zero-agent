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
        val rows = parse()
        validate(rows)
        block(rows)
    }

    fun screen(): DraftScreen = synchronized(lock) {
        val rows = try { parse() } catch (_: Unavailable) {
            return@synchronized DraftScreen.Failed
        }
        val display = CharacterDraftDisplay(rows)
        try {
            validate(rows)
            DraftScreen.Editable(display)
        } catch (_: Unavailable) {
            DraftScreen.Preview(display.heading, display.rows.map {
                (it.opt("title") as? String)?.take(120)?.takeIf(String::isNotBlank) ?: "タイトルなし"
            })
        }
    }

    private fun parse(): JSONArray {
        val source = try {
            Files.readAllBytes(file.toPath()).decodeToString(throwOnInvalidSequence = true)
        } catch (_: NoSuchFileException) {
            return JSONArray()
        } catch (_: IOException) {
            throw Unavailable()
        } catch (_: SecurityException) {
            throw Unavailable()
        }
        return try {
            if (!DraftJsonSyntax(source).isArray()) throw Unavailable()
            val tokener = JSONTokener(source)
            val array = tokener.nextValue() as? JSONArray ?: throw Unavailable()
            if (tokener.nextClean() != '\u0000') throw Unavailable()
            array
        } catch (_: JSONException) {
            throw Unavailable()
        }
    }

    private fun validate(array: JSONArray) {
        val ids = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: throw Unavailable()
            val id = row.opt("id") as? String ?: throw Unavailable()
            if (id.isBlank() || !ids.add(id) || row.opt("created_at") !is Number ||
                row.opt("status") !is String) throw Unavailable()
            if (row.has("image_path") && row.opt("image_path") !is String) throw Unavailable()
            if (row.has("image_paths")) {
                val paths = row.optJSONArray("image_paths") ?: throw Unavailable()
                if ((0 until paths.length()).any { paths.opt(it) !is String }) throw Unavailable()
            }
        }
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
