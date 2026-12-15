package com.zeroagent.app

internal fun manualImportHandoff(status: String): String? {
    val reason = when (status) {
        "copy_failed" -> "投稿用コピーの取り込みに失敗しました。"
        "ambiguous" -> "保存候補が複数あります。"
        "copy_outcome_unknown", "error", "unavailable" -> "保存結果を確認できません。"
        else -> return null
    }
    return reason + "再生成・再ダウンロード・再コピーはせず、既存の画面で保存先と、今回の画像が重複なく4枚そろっているかをご自身で確認してください。"
}
