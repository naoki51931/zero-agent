package com.zeroagent.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

internal enum class FolderAccess(val message: String) {
    UNSET("保存先が未設定です。フォルダを選択してください"),
    LOST("保存先の権限が失効したか確認できません。フォルダを再選択してください"),
    READ_ONLY("保存先は読み取りのみです。読み書きを許可して再選択してください"),
    READY("保存先の永続読み書き権限を確認しました");

    companion object {
        fun classify(tree: String, read: Boolean, write: Boolean) = when {
            tree.isBlank() -> UNSET
            !read -> LOST
            !write -> READ_ONLY
            else -> READY
        }
    }
}

internal const val LOCAL_PENDING = "download_permission_pending"
internal const val LOCAL_SAVED = "local_import_saved"

internal object SeaArtFolder {
    const val KEY = "seaartDownloadTree"
    const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    fun access(context: Context, tree: String): FolderAccess {
        if (tree.isBlank()) return FolderAccess.UNSET
        return try {
            val uri = Uri.parse(tree)
            if (!DocumentsContract.isTreeUri(uri)) return FolderAccess.LOST
            val grant = context.contentResolver.persistedUriPermissions.singleOrNull { it.uri == uri }
            FolderAccess.classify(tree, grant?.isReadPermission == true, grant?.isWritePermission == true)
        } catch (_: RuntimeException) {
            FolderAccess.LOST
        }
    }

    fun select(candidate: String?, flags: Int, required: String?, take: () -> Unit,
               verify: () -> FolderAccess, save: () -> Boolean): Boolean {
        if (candidate.isNullOrBlank() || (flags and RW) != RW ||
            (required != null && required != candidate)) return false
        return try {
            take()
            verify() == FolderAccess.READY && save()
        } catch (_: RuntimeException) {
            false
        }
    }

    // Bind the file evidence to the exact request, including this run of the draft.
    fun request(get: (String) -> String): String {
        val fields = listOf(KEY, "seaartPendingId", "seaartPendingSince", "seaartSelectedAssetId",
            "seaartExpectedDownloadName", "seaartDownloadIntentAt").map(get)
        if (fields.any { it.isBlank() }) return ""
        return fields.joinToString("") { "${it.length}:$it" }
    }

    fun canScan(state: String, manual: Boolean) =
        state == "download_requested" || (manual && state == LOCAL_PENDING)

    fun afterCopy(localOnly: Boolean, images: Int, completedBefore: Int, total: Int): String = when {
        images == 4 && completedBefore + 1 == total -> "x_post_review_pending"
        localOnly -> LOCAL_SAVED
        images < 4 -> "awaiting_download"
        else -> "awaiting_generate"
    }

    fun matches(request: String, recorded: String, reservation: String) =
        request.isNotEmpty() && request == recorded && reservation.isEmpty()
}
