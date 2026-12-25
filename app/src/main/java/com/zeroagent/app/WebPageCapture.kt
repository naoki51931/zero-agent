package com.zeroagent.app

import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** View.draw is available throughout the supported range. No Accessibility screenshot fallback. */
internal object WebPageCapture {
    fun shouldSchedule(enabled: Boolean, url: String, lastUrl: String) =
        enabled && url != lastUrl && eligible(url)

    fun cancelled(analyzing: Boolean) =
        if (analyzing) "スクショ保存済み／画像認識中止" else "スクショ保存中止"

    suspend fun waitForDraw(started: Long, now: () -> Long, pause: suspend (Long) -> Unit) {
        pause(1300)
        if (now() - started >= 20_000) throw SocketTimeoutException()
    }

    fun eligible(url: String) = url.startsWith("https://") &&
        !Regex("(?i)(login|signin|account|checkout|payment|auth)").containsMatchIn(url)

    suspend fun run(
        sdk: Int,
        requested: Boolean,
        sendRequested: Boolean,
        current: () -> Boolean,
        protected: () -> Boolean,
        canSend: () -> Boolean,
        waitForPage: suspend () -> Unit,
        draw: () -> ByteArray?,
        valid: (ByteArray) -> Boolean,
        save: (ByteArray) -> String,
        analyze: suspend (ByteArray) -> String,
        rememberResult: (String) -> Unit,
        timeoutMs: Long = 20_000
    ): String {
        if (!requested) return "スクショ保存はオフです"
        if (sdk < 26) return "スクショ未保存：非対応"
        var saved = ""
        fun stopped(reason: String) = if (saved.isEmpty()) "スクショ未保存：$reason"
            else "$saved／画像認識中止：$reason"
        suspend fun checkPage(): String? {
            currentCoroutineContext().ensureActive()
            return when {
                !current() -> stopped("画面変更または同意取消")
                protected() -> stopped("保護画面")
                else -> null
            }
        }
        try {
            if (withTimeoutOrNull(timeoutMs) { waitForPage(); true } == null) return stopped("時間切れ")
            checkPage()?.let { return it }
            val bytes = draw()
            if (bytes == null || bytes.isEmpty() || !valid(bytes)) return stopped("画像取得失敗")
            checkPage()?.let { return it }
            saved = "スクリーンショットを保存: " + save(bytes)
            if (!sendRequested) return saved
            checkPage()?.let { return it }
            if (!canSend()) return stopped("送信条件未確認")
            if (bytes.size > 3_000_000) return stopped("画像が大きすぎます")
            val result = withTimeoutOrNull(timeoutMs) { analyze(bytes) } ?: return stopped("時間切れ")
            checkPage()?.let { return it }
            if (!canSend()) return stopped("送信条件未確認")
            if (result.isBlank()) return stopped("応答なし")
            rememberResult(result)
            return saved
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            return stopped("時間切れ")
        } catch (_: SecurityException) {
            return stopped("アクセス拒否")
        } catch (_: UnsupportedOperationException) {
            return stopped("非対応")
        } catch (_: Exception) {
            return stopped("処理失敗")
        }
    }
}
