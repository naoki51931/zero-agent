package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualImportMessageTest {
    private val sensitive = "IOException content://example/private/image.png"

    private fun message(status: String) =
        manualImportMessage(SeaArtDownloadImporter.Result(status, sensitive))

    @Test fun knownProblemsIdentifyStageWithoutReportingSuccessOrDetail() {
        val problems = mapOf(
            "not_pending" to "照合準備",
            "permission_needed" to "読み書きの許可",
            "unavailable" to "一覧を取得できません",
            "not_found" to "未取り込み画像がありません",
            "ambiguous" to "候補が複数",
            "unsupported_format" to "対応していない画像形式",
            "copy_failed" to "登録処理に失敗",
            "copy_outcome_unknown" to "コピーの結果は不明",
            "error" to "原因は不明"
        )
        for ((status, expected) in problems) {
            val text = message(status)
            assertTrue(status, text.contains(expected))
            assertFalse(text.contains("保存しました"))
            assertEquals(manualImportMessage(SeaArtDownloadImporter.Result(status)), text)
        }
    }

    @Test fun unknownStatusIsNeverEchoed() {
        for (status in listOf("", sensitive, "imported_pending")) {
            assertEquals("画像の取り込み結果は不明です", message(status))
        }
    }

    @Test fun savedImageAndCompletedSetAreDistinctWithoutFileNames() {
        assertEquals("画像を1枚保存しました。4枚のセットは未完了です", message("image_saved"))
        assertEquals("今回のセットの画像4枚を保存しました", message("imported"))
    }
}
