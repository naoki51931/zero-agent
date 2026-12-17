package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DraftSaveNoticeTest {
    private val unchecked = "今回の保存結果は未確認。保存した画像をご確認ください"
    private val complete = "画像生成・保存が完了しました。X投稿用の画像と文章を確認してください。"
    private val finalA = roundImportResult("A", "copy-A", 4, 2, 2)

    // Fake the review screen, including a newer handoff visible on redraw.
    private fun render(
        result: SeaArtDownloadImporter.Result?,
        current: String = "A",
        ready: String = current,
        name: String = "copy-A",
        rows: List<String?> = listOf("A", "B")
    ) = draftSaveNotice(result, current, ready, name, rows)

    @Test fun onlyFinalRoundCanConfirmEvenWithIdenticalSavedValues() {
        val between = roundImportResult("A", "copy-A", 4, 1, 2)
        assertEquals("imported", between.status)
        assertEquals("copy-A", between.detail)
        assertEquals(unchecked, render(between))
        assertEquals(unchecked, render(between, current = "B"))
        assertEquals(complete, render(finalA))
        assertEquals(complete, render(roundImportResult("A", "copy-A", 4, 1, 1)))
    }

    @Test fun lateResultMustMatchCurrentHandoffAndUniqueDraft() {
        assertEquals(unchecked, render(finalA, current = "B"))
        assertEquals(unchecked, render(finalA, ready = "B"))
        assertEquals(unchecked, render(finalA, name = "new-copy"))
        assertEquals(unchecked, render(finalA, rows = listOf("B")))
        assertEquals(unchecked, render(finalA, rows = listOf("A", "A")))
    }

    @Test fun reopenAndUnknownCannotConfirm() {
        assertEquals(complete, render(finalA))
        assertEquals(unchecked, render(null))
        assertEquals(unchecked, render(SeaArtDownloadImporter.Result("imported", "copy-A")))
        assertEquals(unchecked, render(finalA.copy(status = "copy_outcome_unknown")))
        assertEquals(unchecked, render(SeaArtDownloadImporter.Result("not_pending")))
    }

    @Test fun inconsistentCountersCannotConfirm() {
        assertEquals(unchecked, render(roundImportResult("A", "copy-A", 5, 2, 2)))
        assertEquals(unchecked, render(roundImportResult("A", "copy-A", 4, 3, 2)))
    }
}
