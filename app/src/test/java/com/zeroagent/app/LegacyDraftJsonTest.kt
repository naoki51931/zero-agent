package com.zeroagent.app

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyDraftJsonTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = CharacterDraftStore(temp.root) { error("No image access") }
    private fun manifest() = File(temp.newFolder("character_drafts"), "drafts.json")

    // 6f0a7e0, before f34e5f8 added generation settings and af93bbd added image_paths.
    private val legacy = """{"id":"old-A01","created_at":101,"status":"ready_for_post_review",
        "title":"合成","rationale":"例","prompt":"synthetic illustration","negative_prompt":"blur",
        "caption":"下書き","source_count":1,"source_type":"unverified_x_image_likes",
        "image_path":"/synthetic/draft_101.png","extra":{"tags":["a",2]}}"""

    @Test fun editOnlySettingsAcrossReopen() {
        val file = manifest()
        val second = JSONObject(legacy).put("id", "102").put("seaart_model", "old")
            .put("seaart_lora", "").put("lora_hint", "hint").put("image_path", "/synthetic/draft_102.png")
        val source = "[$legacy,$second]"
        file.writeText(source)
        val before = store().list()
        assertEquals(source, file.readText())
        assertFalse(before.getJSONObject(0).has("seaart_model"))
        assertTrue(store().updateGenerationSettings("old-A01", "model", "style"))
        val expected = JSONArray(source)
        expected.getJSONObject(0).put("seaart_model", "model").put("seaart_lora", "style")
        assertEquals(expected.toString(), store().list().toString())
        assertTrue(store().updateGenerationSettings("102", "new", "other"))
        expected.getJSONObject(1).put("seaart_model", "new").put("seaart_lora", "other")
        assertEquals(expected.toString(), store().list().toString())
    }

    @Test fun unsupportedInputSurvivesEditAndAdd() {
        val file = manifest()
        for (source in listOf("""{"drafts":[$legacy]}""", "[$legacy] []", "[$legacy,42]", "[$legacy,{}]",
            "[$legacy", "[$legacy,$legacy]", "[$legacy]\u0000", "",
            "[${JSONObject(legacy).put("id", 42)}]", "[${JSONObject(legacy).put("image_paths", false)}]")) {
            file.writeText(source)
            assertThrows(DraftManifest.Unavailable::class.java) { store().list() }
            assertFalse(store().updateGenerationSettings("old-A01", "new", ""))
            assertEquals(source, file.readText())
            assertThrows(DraftManifest.Unavailable::class.java) { store().add(JSONObject()) }
            assertEquals(source, file.readText())
        }
    }

    @Test fun absentFileStillAllowsFirstAdd() {
        val id = store().add(JSONObject().put("title", "合成"))
        assertEquals(id, store().list().getJSONObject(0).getString("id"))
    }

    @Test fun malformedUtf8InsideStringStopsBothWrites() {
        val file = manifest()
        val bytes = "[$legacy]".toByteArray()
        bytes[bytes.indexOf('A'.code.toByte())] = 0xff.toByte()
        file.writeBytes(bytes)
        assertFalse(store().updateGenerationSettings("old-A01", "model", ""))
        assertThrows(DraftManifest.Unavailable::class.java) { store().add(JSONObject()) }
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun concurrentStoresKeepEveryAdditionAndLegacyEdit() {
        val file = manifest()
        file.writeText("[$legacy]")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..32).map { n ->
                pool.submit<String> { store().add(JSONObject().put("n", n)) }
            }
            assertTrue(store().updateGenerationSettings("old-A01", "new", ""))
            val ids = tasks.map { it.get() }
            val rows = store().list()
            assertEquals(33, rows.length())
            assertEquals("new", rows.getJSONObject(0).getString("seaart_model"))
            assertEquals(32, ids.toSet().size)
            assertEquals(ids.toSet(), (1..32).map { rows.getJSONObject(it).getString("id") }.toSet())
            assertEquals(listOf("drafts.json"), file.parentFile!!.list()!!.toList())
        } finally {
            pool.shutdownNow()
        }
    }
}
