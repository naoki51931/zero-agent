package com.zeroagent.app

import java.io.OutputStream

internal enum class SaveStatus(val message: String) {
    BOTH("診断ログを端末内と共有領域に保存しました"),
    LOCAL("診断ログの保存を確認できたのは端末内のみです"),
    SHARED("診断ログの保存を確認できたのは共有領域のみです"),
    UNKNOWN("診断ログの保存先を確認できませんでした")
}

internal fun diagnosticSaveMessage(
    local: () -> Unit,
    shared: () -> OutputStream?,
    payload: String
): String {
    val localSaved = try {
        local()
        true
    } catch (_: Exception) {
        false
    }
    val sharedSaved = try {
        shared()?.use { it.write(payload.toByteArray(Charsets.UTF_8)) } != null
    } catch (_: Exception) {
        false
    }
    return when {
        localSaved && sharedSaved -> SaveStatus.BOTH
        localSaved -> SaveStatus.LOCAL
        sharedSaved -> SaveStatus.SHARED
        else -> SaveStatus.UNKNOWN
    }.message
}
