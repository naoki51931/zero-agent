package com.zeroagent.app

internal enum class ScreenshotLimit(val label: String) {
    UNSUPPORTED("この端末では利用不可（Android 11 以上が必要）"),
    DENIED("画面取得が拒否されました"),
    INTERVAL("取得間隔の制限で一時的に取得できません"),
    STALE("画面または操作が変わったため停止しました"),
    TIMEOUT("取得処理が時間切れになりました"),
    FAILED("画面の取得または保存に失敗しました");

    companion object {
        fun forSdk(sdk: Int): ScreenshotLimit? = if (sdk < 30) UNSUPPORTED else null

        // AccessibilityService.ERROR_TAKE_SCREENSHOT_* values, independent of Android runtime.
        fun forCallback(code: Int): ScreenshotLimit = when (code) {
            2, 6 -> DENIED // NO_ACCESSIBILITY_ACCESS, SECURE_WINDOW
            3 -> INTERVAL // INTERVAL_TIME_SHORT
            else -> FAILED
        }
    }
}
