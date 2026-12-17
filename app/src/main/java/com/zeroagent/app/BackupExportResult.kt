package com.zeroagent.app

internal fun backupExportResult(label: String, export: () -> String): String =
    try {
        export()
    } catch (_: Exception) {
        // Provider exceptions can include the destination URI and document ID.
        "${label}の書き出しに失敗しました。保存先を確認してください。"
    }
