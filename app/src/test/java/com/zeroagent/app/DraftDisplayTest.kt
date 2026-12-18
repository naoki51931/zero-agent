package com.zeroagent.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DraftDisplayTest {
    @Test fun reopenMatrix() {
        val review = "x_post_review_pending"
        val reference = "画像参照あり（ファイル未確認）"
        val insufficient = "中断位置は情報不足"
        val path = "draft_7_1.img"
        fun ready() = JSONObject().put("id", "7").put("status", "ready_for_post_review")
        fun current() = ready().put("image_path", path).put("image_paths", JSONArray().put(path))
        fun check(row: Any, expected: String?, state: String = review, pendingId: String = "7") {
            val rows = JSONArray(JSONArray().put(row).toString())
            val position = rows.optJSONObject(0)?.let { draftPosition(it, uniqueDraftIds(rows)) }
            assertEquals(expected, position?.status)
            assertEquals(expected == reference, position?.review != null)
            // No pending ID, even a matching one, can certify this run on reopen.
            val panel = draftSaveNotice(state, pendingId, "7", uniqueDraftIds(rows))!!
            assertTrue(panel.contains("未確認"))
            assertEquals(state == review && (pendingId != "7" || row == 9), panel.contains("特定できません"))
        }
        check(current(), reference)
        check(ready().put("image_path", "draft_7.png"), reference)
        check(ready(), insufficient)
        check(current(), reference, pendingId = "8")
        check(ready().put("status", "awaiting_image"), "awaiting_image", "awaiting_generate")
        check(current().put("image_paths", JSONArray().put("draft_8_1.img")), insufficient)
        check(current(), reference, "generation_result_unknown")
        check(9, null)
    }

    @Test fun manualSaveOnlyConfirmsTheSelectedImage() {
        assertTrue(manualImageNotice(true).contains("1枚を端末内に保存しました"))
        assertTrue(manualImageNotice(true).contains("4枚の完了は未確認"))
        assertFalse(manualImageNotice(false).contains("保存しました"))
        assertTrue(draftSaveNotice("x_post_review_pending", "7", "7", setOf("7"))!!.contains("未確認"))
        assertTrue(draftSaveNotice("download_result_unknown", "7", "7", setOf("7"))!!.contains("結果不明"))
        assertNull(draftSaveNotice("", "7", "7", setOf("7")))
    }
}
