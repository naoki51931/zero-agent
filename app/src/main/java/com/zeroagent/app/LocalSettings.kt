package com.zeroagent.app

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Device-local settings. The OpenRouter key is encrypted with Android Keystore. */
class LocalSettings(context: Context) {
    private class Session(context: Context) {
        private val app = context.applicationContext
        private val master by lazy {
            MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        }

        private fun encrypted(name: String) = EncryptedSharedPreferences.create(
            app, name, master, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        val ticket = try {
            val directory = context.noBackupFilesDir
            RestoreTicket.open(directory.toPath()) {
                val fd = Os.open(directory.path, OsConstants.O_RDONLY, 0)
                try { Os.fsync(fd) } finally { Os.close(fd) }
            }
        } catch (_: Exception) { null }

        val stores = SettingsStores(ticket, ::encrypted) { name ->
            app.getSharedPreferences(name, Context.MODE_PRIVATE).all.isNotEmpty()
        }

        // A delayed caller from a former process must not match revision zero.
        val gate = RestoreGate(
            initiallyBlocked = try { !stores.load() } catch (_: Exception) { true },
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
    private val stores = session.stores

    val restoreUnknown get() = gate.unknown
    fun revision() = synchronized(gate) { gate.revision }

    internal fun snapshot() = synchronized(gate) {
        check(!gate.unknown)
        stores.values()
    }

    internal fun restore(expected: Long, patch: Map<String, String>) = synchronized(gate) {
        require(patch.isNotEmpty() && BackupV1.names.containsAll(patch.keys))
        gate.commit(expected) {
            stores.publish(patch)
            true
        }
    }

    internal fun saveChanges(changes: Map<String, String>) = synchronized(gate) {
        if (changes.isEmpty() || gate.unknown) return@synchronized
        require(BackupV1.names.containsAll(changes.keys))
        gate.changed()
        stores.edit(changes).apply()
    }

    fun get(name: String, fallback: String = ""): String = synchronized(gate) {
        if (name !in BackupV1.names) return@synchronized stores.legacy.getString(name, fallback) ?: fallback
        if (gate.unknown) return@synchronized fallback
        stores.settings.getString(name, fallback) ?: fallback
    }

    /** A stop, restore, or competing reservation invalidates the scan. */
    internal fun reserveImport(expected: Long, assetId: String): Long? = synchronized(gate) {
        if (gate.unknown || gate.revision != expected || assetId.isBlank() ||
            get("seaartPendingState") != "download_requested" ||
            get("seaartSelectedAssetId") != assetId || get("seaartImportReservation").isNotEmpty()
        ) return@synchronized null
        if (!putAllDurably("seaartImportReservation" to assetId)) return@synchronized null
        gate.revision
    }

    /** Persist the guard before issuing a non-idempotent external UI action. */
    fun putAllDurably(vararg values: Pair<String, String>): Boolean = synchronized(gate) {
        val keys = values.mapTo(mutableSetOf()) { it.first }
        if (!gate.permitsWrite(keys)) return@synchronized false
        if (keys.any { it in BackupV1.names } && !BackupV1.names.containsAll(keys)) return@synchronized false
        gate.changed()
        stores.edit(values.toMap()).commit()
    }

    fun put(name: String, value: String) = synchronized(gate) {
        if (!gate.permitsWrite(listOf(name))) return@synchronized
        gate.changed()
        stores.edit(mapOf(name to value)).apply()
    }
}
