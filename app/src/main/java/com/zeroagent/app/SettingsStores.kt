package com.zeroagent.app

import android.content.SharedPreferences
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** Serialized by LocalSettings. The legacy file always owns all non-backup records.
 * Only an explicit restore can switch the nine settings to the isolated file. */
internal class SettingsStores(
    private val ticket: RestoreTicket?,
    open: (String) -> SharedPreferences,
    private val exists: (String) -> Boolean
) {
    private companion object {
        const val LEGACY = "zero_agent_settings"
        const val RESTORED = "zero_agent_restored_settings_v1"
        const val MANIFEST = "restored_fields_v1"
    }

    val legacy by lazy { open(LEGACY) }
    private val restored by lazy { open(RESTORED) }
    private var generation: String? = null
    private var baseline = ""
    val settings get() = if (generation == null) legacy else restored

    // Stored only inside the encrypted manifest. Detect later edits by an older
    // app without copying superseded plaintext into the routing file.
    private fun stamp(read: (String) -> String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (name in BackupV1.names.sorted()) {
            val bytes = read(name)?.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes?.size ?: -1).array())
            if (bytes != null) digest.update(bytes)
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    private fun legacyStamp() = stamp { legacy.getString(it, null) }

    private fun manifest(id: String, values: Map<String, *>) =
        id + ":" + baseline + ":" + stamp { values[it] as String? }

    fun load(): Boolean {
        if (ticket == null || !ticket.clearAtStartup()) return false
        val selected = ticket.generation()
        if (selected == null) return !exists(RESTORED)
        if (!exists(LEGACY) || !exists(RESTORED)) return false
        baseline = legacyStamp()
        val contents = restored.all
        val keys = contents.keys - MANIFEST
        if (keys.isEmpty() || !BackupV1.names.containsAll(keys)) return false
        if (keys.any { contents[it] !is String } || contents[MANIFEST] != manifest(selected, contents)) return false
        generation = selected
        return true
    }

    fun values() = BackupV1.names.mapNotNull { name ->
        settings.getString(name, null)?.let { name to it }
    }.toMap()

    fun publish(patch: Map<String, String>) {
        require(patch.isNotEmpty() && BackupV1.names.containsAll(patch.keys))
        generation = checkNotNull(ticket).publish(generation) { next ->
            if (generation == null) {
                check(!exists(RESTORED))
                baseline = legacyStamp()
            } else {
                check(legacyStamp() == baseline)
            }
            val merged = values() + patch
            val expected = merged + (MANIFEST to manifest(next, merged))
            val edit = restored.edit()
            expected.forEach { (key, value) -> edit.putString(key, value) }
            edit.commit() && restored.all == expected
        }
    }

    fun edit(changes: Map<String, String>): SharedPreferences.Editor {
        val id = generation
        val edit = if (changes.keys.none { it in BackupV1.names }) {
            legacy.edit()
        } else {
            require(BackupV1.names.containsAll(changes.keys))
            if (id == null) legacy.edit()
            else restored.edit().putString(MANIFEST, manifest(id, values() + changes))
        }
        changes.forEach { (key, value) -> edit.putString(key, value) }
        return edit
    }
}
