package com.zeroagent.app

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Device-local settings. The OpenRouter key is encrypted with Android Keystore. */
class LocalSettings(context: Context) {
    private data class ActiveCopy(val revision: Long, val release: () -> Unit)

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

        val copyTicket = ticket?.copyFinalization()
        var copy: ActiveCopy? = null
        var actionRevision = 0L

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
        session.actionRevision++
        gate.commit(expected) {
            stores.publish(patch)
            true
        }
    }

    internal fun saveChanges(changes: Map<String, String>) = synchronized(gate) {
        if (changes.isEmpty() || gate.unknown) return@synchronized
        require(BackupV1.names.containsAll(changes.keys))
        session.actionRevision++
        gate.changed()
        stores.edit(changes).apply()
    }

    fun get(name: String, fallback: String = ""): String = synchronized(gate) {
        if (name !in BackupV1.names) return@synchronized stores.legacy.getString(name, fallback) ?: fallback
        if (gate.unknown) return@synchronized fallback
        stores.settings.getString(name, fallback) ?: fallback
    }

    internal fun copyPending() = synchronized(gate) {
        session.copy != null || get("seaartImportReservation").isNotEmpty() || session.copyTicket?.clearAtStartup() != true
    }

    internal fun actionRevision() = synchronized(gate) { session.actionRevision }

    internal fun startSeaArt(vararg fields: Pair<String, String>): Boolean = synchronized(gate) {
        val state = get("seaartPendingState")
        if (gate.unknown || copyPending() || (state.isNotBlank() && state != "x_post_review_pending"))
            return@synchronized false
        putAllDurably(*fields)
    }

    internal fun stopSeaArt(): Boolean = synchronized(gate) {
        val state = get("seaartPendingState")
        if (state.endsWith("_unknown")) {
            // A dispatch may still be returning. Preserve its durable no-retry state.
            session.actionRevision++
            return@synchronized true
        }
        val stopped = when (state) {
            "download_requested" -> "download_result_unknown"
            "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu" ->
                "generation_result_unknown"
            else -> ""
        }
        putAllDurably("seaartPendingState" to stopped)
    }

    // Compare again after observing the screen and after dispatch. Never hold
    // the settings monitor across an accessibility call.
    internal fun seaArtStep(expected: Long, state: String): SeaArtIrreversibleStep {
        var dispatched: Long? = null
        var pending: String? = null
        return SeaArtIrreversibleStep(
            readState = { synchronized(gate) {
                if (gate.unknown || session.actionRevision != (dispatched ?: expected) || copyPending()) ""
                else get("seaartPendingState")
            } },
            persist = { writes -> synchronized(gate) {
                if (gate.unknown || session.actionRevision != expected || copyPending() ||
                    get("seaartPendingState") != state || get("seaartPendingId").isBlank()
                ) return@synchronized false
                val saved = try { putAllDurably(*writes) } catch (_: Exception) { false }
                if (!saved) return@synchronized false
                pending = writes.toMap()["seaartPendingState"]
                dispatched = session.actionRevision
                true
            } },
            accept = { next -> synchronized(gate) {
                if (!gate.unknown && dispatched == session.actionRevision && !copyPending() &&
                    get("seaartPendingState") == pending
                ) put("seaartPendingState", next)
            } }
        )
    }

    internal fun ownsImport(expected: Long, job: String, asset: String): Boolean = synchronized(gate) {
        !gate.unknown && session.copy?.revision == expected && gate.revision == expected &&
            get("seaartPendingId") == job &&
            get("seaartPendingState") == "download_requested" &&
            get("seaartSelectedAssetId") == asset && get("seaartImportReservation") == asset &&
            asset.isNotBlank() && job.isNotBlank()
    }

    internal fun finishImport(expected: Long, job: String, asset: String, fields: Map<String, String>): Boolean =
        synchronized(gate) {
            if (!ownsImport(expected, job, asset)) return@synchronized false
            val release = session.copy?.release ?: return@synchronized false
            val update = fields + ("seaartImportReservation" to "")
            if (!commitFields(update) ||
                update.any { (key, value) -> get(key) != value }
            ) return@synchronized false
            release()
            session.copy = null
            true
        }

    /** A stop, restore, or competing reservation invalidates the scan. */
    internal fun reserveImport(expected: Long, assetId: String): Long? = synchronized(gate) {
        if (gate.unknown || gate.revision != expected || assetId.isBlank() ||
            get("seaartPendingState") != "download_requested" ||
            get("seaartSelectedAssetId") != assetId || copyPending()
        ) return@synchronized null
        val release = session.copyTicket?.begin() ?: return@synchronized null
        if (!putAllDurably("seaartImportReservation" to assetId)) return@synchronized null
        session.copy = ActiveCopy(gate.revision, release)
        gate.revision
    }

    /** Persist the guard before issuing a non-idempotent external UI action. */
    fun putAllDurably(vararg values: Pair<String, String>): Boolean = synchronized(gate) {
        val fields = values.toMap()
        fields["seaartImportReservation"]?.let { asset ->
            if (asset.isEmpty() || get("seaartImportReservation").let { it.isNotEmpty() && it != asset })
                return@synchronized false
        }
        commitFields(fields)
    }

    private fun commitFields(fields: Map<String, String>): Boolean {
        val keys = fields.keys
        if (!gate.permitsWrite(keys)) return false
        if (keys.any { it in BackupV1.names } && !BackupV1.names.containsAll(keys)) return false
        session.actionRevision++
        gate.changed()
        return stores.edit(fields).commit()
    }

    fun put(name: String, value: String) = synchronized(gate) {
        if (name == "seaartImportReservation" && (value.isEmpty() || get(name).isNotEmpty())) return@synchronized
        if (!gate.permitsWrite(listOf(name))) return@synchronized
        if (name != "seaartActionLog") session.actionRevision++
        gate.changed()
        stores.edit(mapOf(name to value)).apply()
    }
}
