package com.zeroagent.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Device-local settings. The OpenRouter key is encrypted with Android Keystore. */
class LocalSettings(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "zero_agent_settings",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    internal companion object {
        private val gate = RestoreGate()
        val restoreState = gate.state
        val operationsBlocked get() = gate.unknown
    }

    val restoreUnknown get() = gate.unknown
    fun revision() = synchronized(gate) { gate.revision }

    internal fun snapshot() = synchronized(gate) {
        check(!gate.unknown)
        BackupV1.names.mapNotNull { name -> prefs.getString(name, null)?.let { name to it } }.toMap()
    }

    internal fun restore(expected: Long, patch: Map<String, String>) = synchronized(gate) {
        gate.commit(expected) {
            val editor = prefs.edit()
            patch.forEach { (key, value) -> editor.putString(key, value) }
            editor.commit()
        }
    }

    internal fun saveChanges(changes: Map<String, String>) = synchronized(gate) {
        if (changes.isEmpty() || gate.unknown) return@synchronized
        gate.changed()
        val editor = prefs.edit()
        changes.forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
    }

    fun get(name: String, fallback: String = ""): String = prefs.getString(name, fallback) ?: fallback

    /** Persist the guard before issuing a non-idempotent external UI action. */
    fun putAllDurably(vararg values: Pair<String, String>): Boolean = synchronized(gate) {
        if (!gate.permitsWrite(values.map { it.first })) return@synchronized false
        gate.changed()
        val edit = prefs.edit()
        values.forEach { (name, value) -> edit.putString(name, value) }
        edit.commit()
    }

    fun put(name: String, value: String) = synchronized(gate) {
        if (!gate.permitsWrite(listOf(name))) return@synchronized
        gate.changed()
        prefs.edit().putString(name, value).apply()
    }
}
