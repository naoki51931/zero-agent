package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Outcome

/** One instance per research run. Never infer a reason from the panel's previous text. */
internal class XWaitDisplay(private val token: Int) {
    private var stopReason: String? = null

    fun recordStop(outcome: Outcome): String {
        val reason = when (outcome) {
            Outcome.BLOCKED -> "認証・制限の表示または観測不足のため停止しました"
            Outcome.WRONG_WINDOW -> "検索確定時のXウィンドウから切り替わったため停止しました"
            Outcome.TIMED_OUT -> "指定した語の検索結果を確認できず時間切れになりました"
            else -> error("Not a result wait stop: $outcome")
        }
        stopReason = reason
        return reason
    }

    fun finalText(active: Boolean, currentToken: Int, summary: () -> String): String? {
        if (!active || token != currentToken) return null
        return stopReason ?: summary()
    }
}
