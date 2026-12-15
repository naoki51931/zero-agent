package com.zeroagent.app

internal enum class SeaArtLogFailure(private val label: String) {
    LAUNCH("Chrome起動失敗"),
    ADVANCE("SeaArt advance error");

    fun line(error: Exception): String {
        // Never format the exception, its class name, or its cause for the operation log.
        val category = when (error) {
            is SecurityException -> "権限エラー"
            is java.io.IOException -> "入出力エラー"
            else -> "操作エラー"
        }
        return label + ": " + category + "\\n"
    }
}
