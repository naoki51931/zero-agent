package com.zeroagent.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.zeroagent.app.SeaArtCopyGuard as Guard
import com.zeroagent.app.SeaArtImportPolicy as Policy

object SeaArtDownloadImporter {
    data class Result(val status: String, val detail: String = "")
    private const val STATE = "seaartPendingState"
    private const val PROOF = "seaartCopyProof"
    private const val RESERVATION = "seaartImportReservation"
    private val importerMutex = Mutex()

    @Synchronized fun stop(settings: LocalSettings) {
        val state = settings.get(STATE)
        if (state == Guard.INTERRUPTED || settings.get(RESERVATION).isNotEmpty() && state != Guard.STARTED) return
        if (state == Guard.STARTED || state == Guard.PREPARED || state == Guard.VERIFYING || state == Policy.RESELECT_PROOF) {
            if (state == Guard.STARTED) settings.putAllDurably(STATE to Guard.INTERRUPTED)
            else settings.putAllDurably(STATE to "copy_stopped")
        } else settings.put(STATE, "")
    }

    fun configure(action: () -> Boolean): Boolean {
        if (!importerMutex.tryLock()) return false
        return try { action() } finally { importerMutex.unlock() }
    }

    @Synchronized internal fun pause(settings: LocalSettings, access: FolderAccess): Result {
        val state = settings.get(STATE)
        val waiting = Policy.waiting(state, settings.get(RESERVATION))
            ?: return if (state == Guard.VERIFYING) Result("copy_failed", Guard.INCOMPLETE)
                else Result(Guard.STARTED, Guard.UNKNOWN)
        if (!settings.putAllDurably(STATE to waiting, "seaartLastError" to access.message))
            return Result("copy_failed", Guard.CONFLICT)
        return Result("permission_needed", access.message)
    }

    private class Rejected(val reason: String) : Exception()

    suspend fun scan(context: Context, choice: String? = null, manualRequest: String? = null,
                     onScanStart: () -> Unit = {}): Result =
        scanWith(context, AndroidSeaArtDocuments(context), choice, manualRequest, onScanStart)

    internal suspend fun scanWith(context: Context, documents: SeaArtDocuments, choice: String? = null,
                                  manualRequest: String? = null,
                     onScanStart: () -> Unit = {}): Result =
        importerMutex.withLock {
            onScanStart()
            withContext(Dispatchers.IO) {
            val settings = LocalSettings(context)
            try {
                attempt(context, documents, settings, choice, manualRequest) { ensureActive() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: SecurityException) {
                pause(settings, FolderAccess.LOST)
            } catch (e: Exception) {
                when (settings.get(STATE)) {
                    Guard.VERIFYING -> Result("copy_failed", Guard.INCOMPLETE)
                    Guard.STARTED, Guard.INTERRUPTED -> Result(Guard.STARTED, Guard.UNKNOWN)
                    Guard.PREPARED, Guard.REQUEST, Policy.READY -> {
                        if (e is Rejected) {
                            val message = when (e.reason) {
                                "missing_timestamp" -> "更新日時が不明です。今回の画像と確認できないため保留しました"
                                "ambiguous" -> "同名の重複または保存名変更の疑いがあります。取り込みを保留しました"
                                else -> Guard.CONFLICT
                            }
                            synchronized(this@SeaArtDownloadImporter) {
                                if (settings.get(STATE) in setOf(Guard.REQUEST, Policy.READY, Guard.PREPARED))
                                    settings.putAllDurably(STATE to Policy.BLOCKED, "seaartLastError" to message)
                            }
                            Result(e.reason, message)
                        } else Result("copy_failed", Guard.CONFLICT)
                    }
                    else -> Result("error", Guard.CONFLICT)
                }
            }
        } }

    private val keys = listOf("PendingId", "PendingSince", "SelectedAssetId", "RequestedAssetIds",
        "DownloadIntentAt", "ExpectedDownloadName", "DownloadTree", "RepeatCompleted", "RepeatTotal",
        "ImagesInRound", "ImportedNames", "PostCopyUris", "XHandoffReady")

    private fun attempt(context: Context, documents: SeaArtDocuments, settings: LocalSettings, choice: String?, manualRequest: String?, active: () -> Unit): Result {
        val state = settings.get(STATE)
        val proof = settings.get(PROOF)
        val conflict = Result("copy_failed", Guard.CONFLICT)
        val unknown = Result(Guard.STARTED, Guard.UNKNOWN)
        if (state == Guard.INTERRUPTED) return unknown
        if (state == Guard.VERIFYING) return Result("copy_failed", Guard.INCOMPLETE)
        if (state == Guard.STARTED || settings.get(RESERVATION).isNotEmpty()) return unknown
        if (state == Policy.BLOCKED) return Result("copy_failed", settings.get("seaartLastError"))
        if (state == LOCAL_PENDING || state == Policy.RESELECT_PROOF)
            return Result("permission_needed", "元の保存先を再選択してください")
        if (state !in setOf(Guard.REQUEST, Guard.PREPARED, Policy.READY)) return Result("not_pending")
        val recorded = settings.get(Policy.RECORD)
        val access = documents.access(settings.get(SeaArtFolder.KEY))
        if (access != FolderAccess.READY) return pause(settings, access)
        if (!Policy.permits(state, SeaArtFolder.request { settings.get(it) }, recorded,
                settings.get(RESERVATION), proof, choice, manualRequest, access)) return conflict
        fun snapshot() = keys.associateWith { settings.get("seaart$it") }
        val request = snapshot()
        fun current(stage: String, reservation: String) = settings.get(STATE) == stage &&
            settings.get(RESERVATION) == reservation && snapshot() == request &&
            settings.get(Policy.RECORD) == recorded && SeaArtFolder.request { settings.get(it) } == recorded
        fun field(key: String) = request.getValue(key)
        val id = field("PendingId")
        val asset = field("SelectedAssetId")
        val name = field("ExpectedDownloadName")
        val since = field("DownloadIntentAt").toLongOrNull() ?: return conflict
        val completed = field("RepeatCompleted").toIntOrNull() ?: return conflict
        val total = field("RepeatTotal").toIntOrNull() ?: return conflict
        val saved = field("ImagesInRound").toIntOrNull() ?: return conflict
        val used = field("ImportedNames").split("\\n").filter(String::isNotBlank)
        val previous = field("PostCopyUris").split("|").filter(String::isNotBlank)
        val requested = field("RequestedAssetIds").split(',')
        val count = completed * 4 + saved
        if (!id.matches(Regex("[0-9]+")) || field("PendingSince").isBlank() || asset.isBlank() ||
            requested.count { it == asset } != 1 || total !in 1..20 || completed !in 0 until total ||
            saved !in 0..3 || used.size != count || previous.size != count || name in used ||
            used.distinct().size != count || previous.distinct().size != count ||
            field("XHandoffReady").isNotEmpty() || name.startsWith("post_seaart_", true)) return conflict
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = when (extension) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> return conflict
        }
        val tree = Uri.parse(field("DownloadTree"))
        fun requireAccess() {
            if (documents.access(tree.toString()) != FolderAccess.READY) throw SecurityException()
        }
        val root = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, root)
        val prefix = "post_seaart_${id}_${completed + 1}_"
        val outputName = "$prefix$since.$extension"
        val store = CharacterDraftStore(context)
        val slot = store.availableSlot(id) ?: return conflict
        if (slot != count) return conflict
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        fun listing(): Map<Uri, Row> {
            requireAccess()
            val rows = mutableMapOf<Uri, Row>()
            requireNotNull(documents.query(children, columns)).use { cursor ->
                val match = SeaArtDownloadRows.select(cursor, name, since, used.toSet(), System.currentTimeMillis())
                if (match.status in setOf("missing_timestamp", "ambiguous")) throw Rejected(match.status)
                cursor.moveToPosition(-1)
                require(cursor.position == -1)
                val indexes = columns.map { cursor.getColumnIndex(it) }
                while (cursor.moveToNext()) {
                    val doc = requireNotNull(cursor.getString(indexes[0]))
                    require(doc.isNotBlank())
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc)
                    require(uri !in rows)
                    rows[uri] = Row(requireNotNull(cursor.getString(indexes[1])),
                        cursor.getString(indexes[2]).orEmpty(), if (indexes[3] < 0 || cursor.isNull(indexes[3])) 0L
                        else cursor.getLong(indexes[3]), if (cursor.isNull(indexes[4])) -1L else cursor.getLong(indexes[4]))
                }
                if (rows.values.any { it.name == name }) {
                    val selected = match.documentId ?: throw Rejected("copy_failed")
                    require(rows[DocumentsContract.buildDocumentUriUsingTree(tree, selected)]?.name == name)
                }
                require(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
                    !cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR))
            }
            return rows
        }
        fun read(uri: Uri, size: Long): ByteArray {
            require(size in 8L..20_000_000L)
            val bytes = ByteArray(size.toInt())
            java.io.DataInputStream(requireNotNull(documents.input(uri))).use {
                it.readFully(bytes)
                require(it.read() == -1)
            }
            return bytes
        }
        val rows = listing()
        val matches = rows.filterValues { it.name == name }
        if (matches.isEmpty()) return Result("not_found", Guard.CONFLICT)
        val (uri, row) = matches.entries.singleOrNull() ?: return Result("ambiguous", Guard.CONFLICT)
        if (row.mime != mime || row.size !in 8L..20_000_000L ||
            !SeaArtGenerationEvidence.matchesDownload(name, row.name, since, row.modified) ||
            row.modified > System.currentTimeMillis() + 60_000L || uri.toString() in previous) return conflict
        fun clear(files: Map<Uri, Row>) = files.none { (key, value) ->
            Guard.collision(value.name, prefix, outputName, key.toString() in previous)
        }
        if (!clear(rows)) throw Rejected("copy_failed")
        // A partial first read cannot establish the identity of a future retry.
        val checking = if (choice == null) Guard.VERIFYING else Guard.PREPARED
        active()
        synchronized(this) {
            if (!current(state, "") || settings.get(PROOF) != proof) return conflict
            if (choice == null && !settings.putAllDurably(STATE to checking)) return conflict
        }
        val bytes = read(uri, row.size)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outMimeType != mime) return conflict
        val token = Guard.fingerprint(request.values + listOf(uri.toString(), row.toString(),
            outputName, slot.toString()), bytes)
        active()
        synchronized(this) {
            if (!current(checking, "") || settings.get(PROOF) != proof) return conflict
            if (choice == null) {
                if (!settings.putAllDurably(STATE to Guard.PREPARED, PROOF to token)) return conflict
            } else if (proof != token) return conflict
        }

        val images = saved + 1
        val next = SeaArtFolder.afterCopy(choice != null || manualRequest != null, images, completed, total)
        var target: Uri? = null
        val outcome = Guard.run(token, inspect = {
            active()
            val latest = listing()
            if (latest == rows && store.availableSlot(id) == slot &&
                read(uri, row.size).contentEquals(bytes)) token else null
        }, reserve = {
            active()
            requireAccess()
            synchronized(this) {
                current(Guard.PREPARED, "") && settings.get(PROOF) == token &&
                    settings.putAllDurably(STATE to Guard.STARTED, RESERVATION to asset)
            }
        }, copyAndVerify = {
            active()
            requireAccess()
            check(current(Guard.STARTED, asset))
            val dest = requireNotNull(documents.create(parent, mime, outputName))
            val created = listing()
            check(dest !in rows && dest != parent && dest.toString() !in previous &&
                created[dest]?.name == outputName && created[dest]?.size == 0L && created[dest]?.mime == mime &&
                created.values.count { it.name.equals(outputName, true) } == 1 && created - dest == rows)
            active()
            requireAccess()
            check(current(Guard.STARTED, asset))
            requireNotNull(documents.output(dest)).use { it.write(bytes) }
            active()
            check(read(dest, row.size).contentEquals(bytes))
            val written = listing()
            check(written[dest]?.name == outputName && written[dest]?.size == row.size &&
                written[dest]?.mime == mime && written - dest == rows)
            active()
            target = dest
            current(Guard.STARTED, asset) && store.attachImage(id, dest, slot, bytes)
        }, publish = {
            active()
            val updates = listOf(
                "seaartPostCopyName" to outputName,
                "seaartPostCopyUris" to (previous + requireNotNull(target).toString()).joinToString("|"),
                "seaartImportedNames" to (used + name).joinToString("\\n"),
                "seaartImportedFilename" to name,
                "seaartImagesInRound" to (images % 4).toString(),
                "seaartRepeatCompleted" to (completed + images / 4).toString(),
                "seaartXHandoffReady" to if (next == "x_post_review_pending") id else "",
                "seaartLastError" to "", STATE to next, PROOF to "", RESERVATION to ""
            )
            synchronized(this) {
                if (!current(Guard.STARTED, asset)) false
                else if (settings.putAllDurably(*updates.toTypedArray())) true
                else {
                    // A failed SharedPreferences commit can still change its in-memory view.
                    settings.putAllDurably(STATE to Guard.STARTED, RESERVATION to asset, PROOF to token,
                        "seaartXHandoffReady" to "")
                    false
                }
            }
        })
        return when (outcome) {
            Guard.PREPARED -> conflict
            Guard.STARTED -> unknown
            else -> Result(if (images == 4) "imported" else "image_saved", "端末内に保存しました（$images / 4）")
        }
    }

    private data class Row(val name: String, val mime: String, val modified: Long, val size: Long)
}
