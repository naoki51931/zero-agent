package com.zeroagent.app

internal data class SeaArtDiagnostic(val text: String, val refreshAfterMillis: Long? = null)

// Match only the persisted Pause message and the inclusive lifetime in SeaArtAndroidFlow.advance.
private const val LOGIN_NOTICE = "SeaArtに手動でログインしてください。認証後に自動再開します"
private const val WAIT_LIMIT = 15 * 60_000L

internal fun seaArtDiagnostic(read: (String, String) -> String, now: Long): SeaArtDiagnostic {
    val error = read("seaartLastError", "なし")
    val prefix = "直近の操作診断: "
    if (error != LOGIN_NOTICE) return SeaArtDiagnostic(prefix + error)

    val since = read("seaartPendingSince", "").toLongOrNull()
    if (read("seaartPendingState", "") == SeaArtAuthGate.WAITING_STATE && since != null && since > 0) {
        val age = now - since
        if (age in 0L..WAIT_LIMIT) return SeaArtDiagnostic(prefix + error, WAIT_LIMIT - age + 1)
    }
    return SeaArtDiagnostic(prefix + "過去に認証待ちを記録しました。現在の認証待ちは確認できません。")
}
