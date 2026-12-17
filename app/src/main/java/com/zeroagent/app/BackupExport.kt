package com.zeroagent.app

import java.io.OutputStream

/** Each picker result replaces the previous message, including cancellation. */
internal fun <T : Any> backupExportMessage(
    destination: T?,
    failure: String,
    export: (T) -> String
): String {
    if (destination == null) return "バックアップの保存をキャンセルしました"
    return try {
        export(destination)
    } catch (e: Exception) {
        "$failure: ${e.message ?: "不明なエラー"}"
    }
}

internal fun writeResearchBackup(bytes: ByteArray, open: () -> OutputStream?) {
    open()?.use { it.write(bytes) } ?: error("Cannot open destination")
}
