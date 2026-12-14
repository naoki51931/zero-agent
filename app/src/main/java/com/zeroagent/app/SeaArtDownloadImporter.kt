package com.zeroagent.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.io.IOException

/** Uses a user-granted SAF directory, never broad storage permissions. */
object SeaArtDownloadImporter {
    data class Result(val status: String, val detail: String = "")

    private val importerMutex = Mutex()
    fun configure(action: () -> Boolean): Boolean {
        if (!importerMutex.tryLock()) return false
        return try { action() } finally { importerMutex.unlock() }
    }

    suspend fun scan(context: Context, manual: Boolean = false): Result =
        importerMutex.withLock { scanOnce(context, manual) }

    private suspend fun scanOnce(context: Context, manual: Boolean): Result = withContext(Dispatchers.IO) {
        val settings = LocalSettings(context)
        val id = settings.get("seaartPendingId")
        val state = settings.get("seaartPendingState")
        val recovery = state == LOCAL_PENDING
        if (recovery && !manual) return@withContext Result("not_pending")
        val since = settings.get("seaartDownloadIntentAt").toLongOrNull() ?: 0L
        val expectedName = settings.get("seaartExpectedDownloadName")
        val assetId = settings.get("seaartSelectedAssetId")
        if (id.isBlank() || (!recovery && state != "download_requested") || since <= 0L || expectedName.isBlank() || assetId.isBlank() ||
            assetId !in settings.get("seaartRequestedAssetIds").split(','))
            return@withContext Result("not_pending")
        if (settings.get("seaartImportReservation") == assetId) return@withContext Result("copy_outcome_unknown")
        val rawTree = settings.get(SeaArtFolder.KEY)
        val recorded = settings.get("seaartDownloadRequest")
        fun current() = settings.get("seaartPendingState") == state &&
            settings.get("seaartDownloadRequest") == recorded &&
            SeaArtFolder.matches(SeaArtFolder.request { settings.get(it) }, recorded,
                settings.get("seaartImportReservation"))
        fun pause(access: FolderAccess): Result {
            if (settings.get("seaartPendingState") == state && settings.get("seaartPendingId") == id &&
                settings.get("seaartDownloadIntentAt") == since.toString()) {
                settings.putAllDurably("seaartPendingState" to LOCAL_PENDING, "seaartLastError" to access.message)
            }
            return Result("permission_needed", access.message)
        }
        val access = SeaArtFolder.access(context, rawTree)
        if (access != FolderAccess.READY) return@withContext pause(access)
        if (!current()) return@withContext Result("request_mismatch")
        val tree = Uri.parse(rawTree)
        val resolver = context.contentResolver
        try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
            val matches = mutableListOf<Pair<Uri, String>>()
            resolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE
            ), null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val timeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex) ?: continue
                    val mime = cursor.getString(mimeIndex) ?: ""
                    val modified = if (cursor.isNull(timeIndex)) 0L else cursor.getLong(timeIndex)
                    val size = if (cursor.isNull(sizeIndex)) 0L else cursor.getLong(sizeIndex)
                    val lower = name.lowercase(Locale.ROOT)
                    val verifiedFile = !lower.startsWith("post_seaart_") &&
                        SeaArtGenerationEvidence.matchesDownload(expectedName, name, since, modified)
                    val image = mime in setOf("image/png", "image/jpeg", "image/webp") &&
                        (lower.endsWith(".png") || lower.endsWith(".jpg") ||
                            lower.endsWith(".jpeg") || lower.endsWith(".webp"))
                    // Match the exact name from the verified result and a time after download intent.
                    if (!verifiedFile || !image ||
                        modified > System.currentTimeMillis() + 60_000L || size !in 8L..20_000_000L) continue
                    val document = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(idIndex))
                    matches.add(document to name)
                }
            } ?: return@withContext Result("unavailable")
            if (matches.isEmpty()) return@withContext Result("not_found")
            val used = settings.get("seaartImportedNames").split("\\n").filter { it.isNotBlank() }.toSet()
            val fresh = matches.filter { it.second !in used }
            if (fresh.isEmpty()) return@withContext Result("not_found")
            if (fresh.size != 1) return@withContext Result("ambiguous", fresh.size.toString())
            val (uri, name) = fresh.single()
            // Keep the original download. Write a separately named post-ready
            // copy into the user-selected SAF folder (never overwrite files).
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = when (extension) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                else -> return@withContext Result("unsupported_format")
            }
            val completedBefore = settings.get("seaartRepeatCompleted").toIntOrNull() ?: 0
            val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
            val copyName = "post_seaart_${safeId}_${completedBefore + 1}_${System.currentTimeMillis()}.$extension"
            // Never retry a copy after an interruption with an uncertain result.
            if (!current()) return@withContext Result("request_mismatch")
            if (!settings.putAllDurably("seaartImportReservation" to assetId)) return@withContext Result("copy_failed")
            val copyUri = DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, rootId), mime, copyName)
                ?: return@withContext Result("copy_failed", "Could not create post-ready copy")
            try {
                val input = resolver.openInputStream(uri)
                    ?: throw IOException("Cannot read downloaded image")
                val output = resolver.openOutputStream(copyUri, "w")
                    ?: throw IOException("Cannot write post-ready copy")
                input.use { source -> output.use { dest -> source.copyTo(dest) } }
                val store = CharacterDraftStore(context)
                if (!store.attachImage(id, copyUri)) throw IOException("Cannot register post-ready copy")
            } catch (error: Exception) {
                try { DocumentsContract.deleteDocument(resolver, copyUri) } catch (_: Exception) {}
                if (error is SecurityException) return@withContext pause(FolderAccess.LOST)
                return@withContext Result("copy_failed", error.message.orEmpty().take(100))
            }
            if (settings.get("seaartPendingState") != state ||
                settings.get("seaartDownloadRequest") != recorded) return@withContext Result("copy_outcome_unknown")
            settings.put("seaartPostCopyName", copyName)
            val previousUris = settings.get("seaartPostCopyUris")
            settings.put("seaartPostCopyUris", listOf(previousUris, copyUri.toString()).filter { it.isNotBlank() }.joinToString("|"))
            settings.put("seaartImportedNames", (used + name).joinToString("\\n"))
            val imagesInRound = (settings.get("seaartImagesInRound").toIntOrNull() ?: 0) + 1
            settings.put("seaartImagesInRound", imagesInRound.toString())
            if (imagesInRound < 4) {
                settings.put("seaartPendingState", if (recovery) LOCAL_SAVED else "awaiting_download")
                settings.put("seaartImportedFilename", name)
                return@withContext Result("image_saved", "Saved $imagesInRound / 4")
            }
            settings.put("seaartImagesInRound", "0")
            val completed = (settings.get("seaartRepeatCompleted").toIntOrNull() ?: 0) + 1
            val total = (settings.get("seaartRepeatTotal").toIntOrNull() ?: 1).coerceIn(1, 20)
            settings.put("seaartRepeatCompleted", completed.toString())
            settings.put("seaartPendingState", when {
                completed >= total -> "x_post_review_pending"
                recovery -> LOCAL_SAVED
                else -> "awaiting_generate"
            })
            if (completed >= total) settings.put("seaartXHandoffReady", id)
            settings.put("seaartImportedFilename", name)
            Result("imported", copyName)
        } catch (e: SecurityException) {
            pause(FolderAccess.LOST)
        } catch (e: Exception) {
            Result("error", e.message.orEmpty().take(100))
        }
    }
}
