package com.zeroagent.app

// detail はファイル名や例外を含むため、未知の status も含めて固定文言だけを返す。
internal fun manualImportMessage(status: String): String =
    when (status) {
        "not_pending" -> "照合準備：取り込み待ちの対象を確認できません"
        "permission_needed" -> "コピー未実行です。ご自身で元と同じ保存先を再選択し、読み書きの許可を確認してください。別のフォルダは使用できません"
        "unavailable" -> "フォルダの確認：ファイル一覧を取得できません"
        "not_found" -> "画像の照合：条件に合う未取り込み画像がありません"
        "ambiguous" -> "画像の照合：候補が複数あります。コピー未実行です"
        "unsupported_format" -> "形式の確認：対応していない画像形式です"
        "copy_failed" -> "元画像・保存先・依頼または既存コピーの確認ができず、今回はコピー未実行です"
        "missing_timestamp" -> "更新日時が不明なためコピー未実行です"
        SeaArtCopyGuard.VERIFYING -> SeaArtCopyGuard.INCOMPLETE
        SeaArtCopyGuard.STARTED, SeaArtCopyGuard.INTERRUPTED -> "投稿用コピーの結果は不明です。一部だけ作成された可能性があります"
        "image_saved" -> "画像を1枚保存しました。4枚のセットは未完了です"
        "imported" -> "今回のセットの画像4枚を保存しました"
        "error" -> "画像の取り込み中にエラーが発生しました。原因は不明です"
        else -> "画像の取り込み結果は不明です"
    }

private const val CHECK_FOUR = "再生成・再ダウンロード・再コピーはせず、保存先に今回の別々の画像が4枚そろっているかをご自身で確認してください。"

internal fun manualImportHandoff(status: String): String {
    val reason = manualImportMessage(status)
    return when (status) {
        "permission_needed", "image_saved", "imported", "not_pending", "not_found",
        "unsupported_format", SeaArtCopyGuard.VERIFYING -> reason
        "missing_timestamp", "ambiguous", "copy_failed" -> reason + "。再ダウンロードせず、元画像と保存先を手動で確認してください。"
        else -> reason + "。" + CHECK_FOUR
    }
}
