package com.zeroagent.app

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftScreenTest {
    @Test fun duplicateNamesFailBeforeObjectConstruction() {
        for (fields in listOf(
            """"title":"first","title":"last"""",
            """"title":"first","ti\u0074le":"last"""",
            """"extra":{"x":1,"x":2}""",
            """"image_paths":false,"image_paths":[]""",
            """"id":"a""""
        )) {
            val source = """[{"id":"a","created_at":1,"status":"ok",$fields}]"""
            assertEquals(DraftScreen.Failed, protectedScreen(source.toByteArray()))
            assertFalse(DraftJsonSyntax(source).isArray())
        }
    }

    @Test fun namesAreScopedToEachObjectAndCaseSensitive() {
        val drafts = store
        val source = """[{"id":"a","created_at":1,"status":"ok","title":"A","Title":"別",
            "extra":{"title":"nested"},"image_path":"old.png"},$b]"""
        file.writeText(source)
        val screen = drafts.screen() as DraftScreen.Editable
        assertEquals(listOf("B", "A"), screen.display.rows.map { it.getString("title") })
        assertTrue(drafts.updateGenerationSettings("a", "model", ""))
        val row = drafts.list().getJSONObject(0)
        assertEquals("A", row.getString("title"))
        assertEquals("別", row.getString("Title"))
        assertEquals("nested", row.getJSONObject("extra").getString("title"))
        assertEquals("old.png", row.getString("image_path"))
    }

    @get:Rule val temp = TemporaryFolder()
    private val a = """{"id":"a","title":"A","created_at":1,"status":"ok","image_path":"old.png"}"""
    private val b = """{"id":"b","title":"B","created_at":2,"status":"ok","image_paths":[]}"""
    private val old = """{"title":"旧","image_path":"content://private","caption":"secret"}"""
    private val store by lazy { CharacterDraftStore(temp.root) { error("unexpected image access") } }
    private val file get() = File(temp.root, "character_drafts/drafts.json")

    @Test fun absentEmptyAndEditable() {
        fun display() = (store.screen() as DraftScreen.Editable).display
        assertEquals("保存済み生成案: 0 件", display().heading)
        assertFalse(file.exists())
        file.writeText("[]")
        assertEquals("保存済み生成案: 0 件", display().heading)
        file.writeText("[$a,$b]")
        val normal = display()
        assertEquals("保存済み生成案: 2 件", normal.heading)
        assertEquals(listOf("b", "a"), normal.rows.map { it.getString("id") })
        assertTrue(store.updateGenerationSettings("a", "model", ""))
    }

    private fun protectedScreen(bytes: ByteArray): DraftScreen {
        val drafts = store
        file.writeBytes(bytes)
        val screen = drafts.screen()
        assertArrayEquals(bytes, file.readBytes())
        assertThrows(DraftManifest.Unavailable::class.java) { drafts.list() }
        assertThrows(DraftManifest.Unavailable::class.java) { drafts.add(JSONObject()) }
        assertArrayEquals(bytes, file.readBytes())
        assertFalse(drafts.updateGenerationSettings("a", "model", ""))
        assertArrayEquals(bytes, file.readBytes())
        assertFalse(CharacterDraftStore(temp.root) { error("unexpected URI") }.attachImage("a") { error("unexpected input") })
        assertArrayEquals(bytes, file.readBytes())
        return screen
    }

    @Test fun previewContainsOnlyTitles() {
        val mixed = protectedScreen("[$a,null,$old,7,$b]".toByteArray())
        assertEquals(DraftScreen.Preview("保存済み生成案: 3 件（表示できない項目 2 件）",
            listOf("B", "旧", "A")), mixed)
        assertEquals(listOf("旧"), (protectedScreen("[$old]".toByteArray()) as DraftScreen.Preview).titles)
        val invalid = protectedScreen("[false,null]".toByteArray()) as DraftScreen.Preview
        assertTrue(invalid.titles.isEmpty())
        assertFalse(invalid.heading.contains("0 件"))
        assertTrue(protectedScreen("[$a,$a]".toByteArray()) is DraftScreen.Preview)
    }

    @Test fun syntaxErrorsNeverBecomePreviews() {
        for (source in listOf("", "[{", "{}", "[] garbage", "[$a,]", "[,]", "[bad]",
            "[01]", "[/*x*/]", "['text']", "[{key:true}]", "[1e]", "[\"bad\nline\"]")) {
            assertEquals(source, DraftScreen.Failed, protectedScreen(source.toByteArray()))
        }
        assertEquals(DraftScreen.Failed, protectedScreen(byteArrayOf(91, -1, 93)))
    }

    @Test fun unreadableIsNotEmpty() {
        val drafts = store
        assertTrue(file.mkdir())
        assertEquals(DraftScreen.Failed, drafts.screen())
        assertThrows(DraftManifest.Unavailable::class.java) { drafts.add(JSONObject()) }
        assertTrue(file.isDirectory)
    }

    @Test fun jsonEscapesAndNestedMetadata() {
        val drafts = store
        val title = "引用符\" 改行\n バックスラッシュ\\ " + "長".repeat(10000)
        val row = JSONObject(a).put("title", title).put("extra", org.json.JSONArray("[true,false,null,-1.2e3]"))
        file.writeText("[$row]")
        val screen = drafts.screen() as DraftScreen.Editable
        assertEquals(title, screen.display.rows.single().getString("title"))
    }

    @Test fun changedSinceDisplayIsRevalidated() {
        assertTrue(store.screen() is DraftScreen.Editable)
        val bytes = "[$a,null]".toByteArray()
        file.writeBytes(bytes)
        assertFalse(store.updateGenerationSettings("a", "new", ""))
        assertArrayEquals(bytes, file.readBytes())
    }
}
