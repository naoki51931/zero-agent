package com.zeroagent.app

// detail はファイル名や例外を含むため、未知の status も含めて固定文言だけを返す。
internal fun manualImportMessage(result: SeaArtDownloadImporter.Result): String =
    when (result.status) {
        "not_pending" -> "照合準備：取り込み待ちの対象を確認できません"
        "permission_needed" -> "フォルダへのアクセス：読み書きの許可が必要です"
        "unavailable" -> "フォルダの確認：ファイル一覧を取得できません"
        "not_found" -> "画像の照合：条件に合う未取り込み画像がありません"
        "ambiguous" -> "画像の照合：候補が複数あります。手動で選択してください"
        "unsupported_format" -> "形式の確認：対応していない画像形式です"
        "copy_failed" -> "投稿用コピーの作成・登録処理に失敗しました。手動で確認してください"
        "copy_outcome_unknown" -> "投稿用コピーの結果は不明です。重複を避けるため手動で確認してください"
        "image_saved" -> "画像を1枚保存しました。4枚のセットは未完了です"
        "imported" -> "今回のセットの画像4枚を保存しました"
        "error" -> "画像の取り込み中にエラーが発生しました。原因は不明です"
        else -> "画像の取り込み結果は不明です"
    }
