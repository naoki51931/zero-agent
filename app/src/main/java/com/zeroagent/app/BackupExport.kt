package com.zeroagent.app

import java.io.OutputStream

/** Each picker result replaces the previous message, including cancellation. */
internal fun <T : Any> backupExportMessage(
    destination: T?,
    label: String,
    export: (T) -> String
): String {
    if (destination == null) return "バックアップの保存をキャンセルしました"
    return try {
        export(destination)
    } catch (_: Exception) {
        // Provider errors may contain private URIs or file names.
        "${label}の書き出しに失敗しました。"
    }
}

internal fun writeResearchBackup(prepare: () -> ByteArray, open: () -> OutputStream?) {
    val bytes = prepare()
    open()?.use { it.write(bytes) } ?: error("Cannot open destination")
}
