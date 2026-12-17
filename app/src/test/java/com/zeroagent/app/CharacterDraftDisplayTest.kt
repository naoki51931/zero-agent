package com.zeroagent.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CharacterDraftDisplayTest {
    @Test fun empty() {
        val display = CharacterDraftDisplay(JSONArray())
        assertEquals("保存済み生成案: 0 件", display.heading)
        assertEquals(0, display.rows.size)
    }

    @Test fun normalRowsKeepReverseArrayOrder() {
        val first = JSONObject().put("id", "A").put("status", "awaiting_image")
        val second = JSONObject().put("id", "B").put("status", "ready_for_post_review")
        val display = CharacterDraftDisplay(JSONArray().put(first).put(second))
        assertEquals("保存済み生成案: 2 件", display.heading)
        assertEquals(listOf(second, first), display.rows)
    }

    @Test fun invalidOnlyDoesNotClaimEmpty() {
        val display = CharacterDraftDisplay(JSONArray("""[null,7,"text",false,[]]"""))
        assertEquals(0, display.rows.size)
        assertEquals("保存済み生成案: 表示できる生成案はありません（表示できない項目 5 件）", display.heading)
    }

    @Test fun mixedKeepsLegacyObjectsAndReportsSkippedItems() {
        val source = JSONArray("""[{"id":"old","image_path":"old.png"},null,{"id":"new"},7]""")
        val before = source.toString()
        val display = CharacterDraftDisplay(source)
        assertEquals("保存済み生成案: 2 件（表示できない項目 2 件）", display.heading)
        assertEquals(2, display.rows.size)
        assertSame(source.getJSONObject(2), display.rows[0])
        assertSame(source.getJSONObject(0), display.rows[1])
        assertEquals(before, source.toString())
    }

    @Test fun unknownStatusIsStillDisplayed() {
        val row = JSONObject().put("status", "future")
        val display = CharacterDraftDisplay(JSONArray().put(row))
        assertEquals("保存済み生成案: 1 件", display.heading)
        assertSame(row, display.rows.single())
    }
}
