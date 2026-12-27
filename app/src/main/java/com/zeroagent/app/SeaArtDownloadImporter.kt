package com.zeroagent.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException

/** Uses a user-granted SAF directory, never broad storage permissions. */
object SeaArtDownloadImporter {
    data class Result(val status: String, val detail: String = "")

    private val importerMutex = Mutex()
    suspend fun scan(context: Context): Result = importerMutex.withLock { scanOnce(context) }

    private suspend fun scanOnce(context: Context): Result = withContext(Dispatchers.IO) {
        val settings = LocalSettings(context)
        if (settings.restoreUnknown) return@withContext Result("restore_pending")
        val scanRevision = settings.revision()
        if (settings.copyPending()) return@withContext Result("copy_outcome_unknown")
        val id = settings.get("seaartPendingId")
        val state = settings.get("seaartPendingState")
        val since = settings.get("seaartDownloadIntentAt").toLongOrNull() ?: 0L
        val expectedName = settings.get("seaartExpectedDownloadName")
        val assetId = settings.get("seaartSelectedAssetId")
        if (id.isBlank() || state != "download_requested" || since <= 0L || expectedName.isBlank() || assetId.isBlank() ||
            assetId !in settings.get("seaartRequestedAssetIds").split(','))
            return@withContext Result("not_pending")
        val rawTree = settings.get("seaartDownloadTree")
        if (rawTree.isBlank()) return@withContext Result("permission_needed")
        val tree = Uri.parse(rawTree)
        if (context.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission && it.isWritePermission })
            return@withContext Result("permission_needed")
        val resolver = context.contentResolver
        try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
            val matches = mutableListOf<Triple<Uri, String, Long>>()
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
                    matches.add(Triple(document, name, size))
                }
            } ?: return@withContext Result("unavailable")
            if (matches.isEmpty()) return@withContext Result("not_found")
            val used = settings.get("seaartImportedNames").split("\\n").filter { it.isNotBlank() }.toSet()
            val fresh = matches.filter { it.second !in used }
            if (fresh.isEmpty()) return@withContext Result("not_found")
            if (fresh.size != 1) return@withContext Result("ambiguous", fresh.size.toString())
            val (uri, name, expectedSize) = fresh.single()
            // Keep the original download. Write a separately named post-ready
            // copy into the user-selected SAF folder. Provider behavior can vary.
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = when (extension) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                else -> return@withContext Result("unsupported_format")
            }
            val completedBefore = settings.get("seaartRepeatCompleted", "0").toIntOrNull()
                ?: return@withContext Result("copy_outcome_unknown")
            val images = (settings.get("seaartImagesInRound", "0").toIntOrNull() ?: -1) + 1
            val total = settings.get("seaartRepeatTotal", "1").toIntOrNull() ?: 0
            if (images !in 1..4 || total !in 1..20 || completedBefore !in 0 until total)
                return@withContext Result("copy_outcome_unknown")
            val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
            val copyName = "post_seaart_${safeId}_${completedBefore + 1}_${System.currentTimeMillis()}.$extension"
            // Never retry a copy after an interruption with an uncertain result.
            if (settings.restoreUnknown) return@withContext Result("restore_pending")
            ensureActive()
            val reservation = settings.reserveImport(scanRevision, assetId)
                ?: return@withContext Result("copy_outcome_unknown")
            if (!settings.ownsImport(reservation, id, assetId))
                return@withContext Result("copy_outcome_unknown")
            val copyUri = DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, rootId), mime, copyName)
                ?: return@withContext Result("copy_failed", "Could not create post-ready copy")
            fun current(): Boolean {
                ensureActive()
                return settings.ownsImport(reservation, id, assetId)
            }
            if (copyUri == uri || !current()) return@withContext Result("copy_outcome_unknown")
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val bytes = resolver.openInputStream(uri)?.use { source ->
                resolver.openOutputStream(copyUri, "w")?.use { dest ->
                    java.security.DigestInputStream(source, digest).copyTo(dest)
                }
            }
            if (bytes != expectedSize || !current()) return@withContext Result("copy_outcome_unknown")
            // attachImage reopens the SAF copy and checks the local file and manifest.
            if (!CharacterDraftStore(context).attachImage(id, copyUri, digest.digest()) || !current())
                return@withContext Result("copy_outcome_unknown")

            val previousUris = settings.get("seaartPostCopyUris")
            val completed = completedBefore + if (images == 4) 1 else 0
            val fields = mutableMapOf(
                "seaartPostCopyName" to copyName,
                "seaartPostCopyUris" to listOf(previousUris, copyUri.toString()).filter { it.isNotBlank() }.joinToString("|"),
                "seaartImportedNames" to (used + name).joinToString("\\n"),
                "seaartImportedFilename" to name,
                "seaartImagesInRound" to (images % 4).toString(),
                "seaartRepeatCompleted" to completed.toString(),
                "seaartPendingState" to when {
                    images < 4 -> "awaiting_download"
                    completed < total -> "awaiting_generate"
                    else -> "x_post_review_pending"
                }
            )
            if (completed == total) fields["seaartXHandoffReady"] = id
            ensureActive()
            if (!settings.finishImport(reservation, id, assetId, fields))
                return@withContext Result("copy_outcome_unknown")
            if (images < 4) Result("image_saved", "Saved $images / 4") else Result("imported", copyName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Result("permission_needed")
        } catch (e: Exception) {
            Result("copy_outcome_unknown")
        }
    }
}
