package com.zeroagent.app

/** One instance per research run. No query, action or observation is retained. */
internal class XSearchHandoff {
    private var stopped = false

    fun confirm(destination: XSearchEvidence.Destination, submit: () -> Boolean): Boolean {
        if (stopped) return false
        stopped = destination != XSearchEvidence.Destination.UNCONFIRMED || !submit()
        return !stopped
    }

    fun finalText(previous: String, logLocation: () -> String): String =
        if (stopped) {
            "Xの検索語または検索確定を確認できず停止。X公式アプリで本人が検索欄と結果を確認してください。" +
                "認証は本人のみ。送信済み・不明なら再検索しないでください。" +
                "未送信で認証不要と確認できた場合のみ、既に検索した語を除きXを前面にして「Xアプリで市場調査（閲覧のみ）」を押してください。"
        } else {
            previous.take(160) + "\n診断ログ: " + logLocation()
        }
}
