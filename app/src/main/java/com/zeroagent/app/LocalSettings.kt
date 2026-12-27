package com.zeroagent.app

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Device-local settings. The OpenRouter key is encrypted with Android Keystore. */
class LocalSettings(context: Context) {
    private class Session(context: Context) {
        val ticket = try {
            val directory = context.noBackupFilesDir
            RestoreTicket.open(directory.toPath()) {
                val fd = Os.open(directory.path, OsConstants.O_DIRECTORY or OsConstants.O_RDONLY, 0)
                try { Os.fsync(fd) } finally { Os.close(fd) }
            }
        } catch (_: Exception) { null }

        // A delayed caller from a former process must not match revision zero.
        val gate = RestoreGate(
            initiallyBlocked = try { ticket?.clearAtStartup() != true } catch (_: Exception) { true },
            initialRevision = java.security.SecureRandom().nextLong()
        )
    }

    internal companion object {
        @Volatile private var process: Session? = null
        val restoreState get() = checkNotNull(process).gate.state
        val operationsBlocked get() = process?.gate?.unknown ?: true
    }

    private val session = synchronized(LocalSettings::class.java) {
        process ?: Session(context).also { process = it }
    }
    private val gate = session.gate

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "zero_agent_settings",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    val restoreUnknown get() = gate.unknown
    fun revision() = synchronized(gate) { gate.revision }

    internal fun snapshot() = synchronized(gate) {
        check(!gate.unknown)
        BackupV1.names.mapNotNull { name -> prefs.getString(name, null)?.let { name to it } }.toMap()
    }

    internal fun restore(expected: Long, patch: Map<String, String>) = synchronized(gate) {
        gate.commit(expected) {
            checkNotNull(session.ticket).commit {
                val editor = prefs.edit()
                patch.forEach { (key, value) -> editor.putString(key, value) }
                editor.commit() && patch.all { (key, value) -> prefs.getString(key, null) == value }
            }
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
