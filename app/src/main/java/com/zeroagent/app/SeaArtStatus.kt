package com.zeroagent.app

internal fun seaArtStatus(state: String, diagnostic: String, copyPending: Boolean): String {
    val prefix = "SeaArt操作状態: $state。"
    val results = "SeaArtの既存の生成履歴で、今回の時刻と画像を確認してください。"
    val files = "端末の保存先で、画像の内容・ファイル名・保存日時を確認してください。"
    val normal = "結果IDとダウンロード後のファイル名・日時が一致する場合だけ取り込みます。照合できない場合は手動で保存・選択してください。"
    val guidance = when (state) {
        "generation_submission_unknown" -> "生成が受け付けられたか不明です。$results"
        "generation_result_unknown" -> {
            // Missing baseline data also leads here, without a timeout.
            val reason = if ("時間切れ" in diagnostic) "結果または保存の確認が時間切れになりました。"
                else "今回の生成結果を確認できません。"
            reason + results + files
        }
        "download_intent_unknown" -> "ダウンロード操作が受け付けられたか不明です。$files"
        "download_result_unknown" -> "ダウンロードした画像の保存を確認できません。$files"
        "download_requested" -> if (copyPending) "投稿用コピーの保存結果が不明です。$files" else return prefix + normal
        else -> return prefix + normal
    }
    return prefix + guidance + "今回の4枚すべての保存完了は未確認です。重複を防ぐため、生成やダウンロードを繰り返さないでください。"
}
