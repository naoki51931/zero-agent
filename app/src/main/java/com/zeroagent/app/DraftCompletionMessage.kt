package com.zeroagent.app

/** Mirrors the saved handoff state for display only. Does not verify the images. */
internal fun draftCompletionMessage(pendingState: String): String? =
    if (pendingState == "x_post_review_pending") {
        "画像生成・保存が完了しました。X投稿用の画像と文章を確認してください。"
    } else null
