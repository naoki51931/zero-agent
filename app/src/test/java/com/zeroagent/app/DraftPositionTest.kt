package com.zeroagent.app

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class DraftPositionTest {
    private fun reload(json: String): List<DraftPosition> {
        val rows = JSONArray(json)
        val ids = uniqueDraftIds(rows)
        return (rows.length() - 1 downTo 0).map { draftPosition(rows.getJSONObject(it), ids) }
    }

    private val unknown = DraftPosition("中断位置は情報不足")
    private val reference = DraftPosition("画像参照あり（ファイル未確認）", "投稿前に画像と文章を手動で確認してください。自動投稿は行いません。")

    @Test fun reloadKeepsReviewWithItsOwner() {
        val result = reload("""[
            {"id":"1","status":"ready_for_post_review","image_path":"/fake/draft_1.png"},
            {"id":"2","status":"ready_for_post_review","image_path":"/fake/draft_1.png"},
            {"id":"3","status":"ready_for_post_review"},
            {"id":"4","status":"ready_for_post_review","image_path":"/fake/draft_4_2.img",
             "image_paths":["/fake/draft_4_1.img","/fake/draft_4_2.img"]},
            {"id":"5","status":"awaiting_image"}
        ]""")
        assertEquals(listOf(DraftPosition("awaiting_image"), reference, unknown, unknown, reference), result)
    }

    @Test fun matchingNamesOnlyEstablishReferences() {
        // Synthetic strings only. No file is created or inspected.
        val result = reload("""[
            {"id":"7","status":"ready_for_post_review","image_path":"/fictional/character_drafts/draft_7.png"},
            {"id":"8","status":"ready_for_post_review","image_path":"/outside/draft_8_1.img",
             "image_paths":["/outside/draft_8_1.img"]}
        ]""")
        assertEquals(listOf(reference, reference), result)
    }

    @Test fun ambiguousRecordsCannotSupplyAPosition() {
        val result = reload("""[
            {"id":"1","status":"ready_for_post_review","image_path":"/fake/draft_1.png"},
            {"id":"1","status":"awaiting_image"},
            {"id":"2","status":"ready_for_post_review","image_path":"/fake/draft_2_1.img",
             "image_paths":["/fake/draft_3_1.img"]},
            {"id":"3","status":"ready_for_post_review","image_path":"/fake/draft_3_1.img",
             "image_paths":["/fake/draft_2_1.img"]},
            {"id":"4","status":"再開可能"},
            {"id":"5","status":"x_post_review_pending"},
            {"id":"6"}
        ]""")
        assertEquals(List(7) { unknown }, result)
    }
}
