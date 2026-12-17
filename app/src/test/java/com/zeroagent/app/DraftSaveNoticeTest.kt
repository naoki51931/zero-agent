package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftSaveNoticeTest {
    @Test fun reopeningDoesNotReuseTheLastImportResult() {
        val labels = mutableListOf<String>()
        fun render(status: String? = null) {
            labels.add(draftSaveNotice(status))
        }

        render("imported")
        render()
        render("not_pending")

        val unchecked = "今回の保存結果は未確認。保存した画像をご確認ください"
        assertEquals(listOf(
            "画像生成・保存が完了しました。X投稿用の画像と文章を確認してください。",
            unchecked, unchecked
        ), labels)
    }
}
