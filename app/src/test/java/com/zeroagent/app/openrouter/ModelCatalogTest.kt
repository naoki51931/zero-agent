package com.zeroagent.app.openrouter

import org.junit.Assert.*
import org.junit.Test

class ModelCatalogTest {
    private val id = "anthropic/claude-opus-5.5"

    @Test fun exactMatchIgnoresDisplayName() {
        val models = parseModels("""{"data":[{"id":"$id","name":"other"}]}""", true)
        assertNull(checkSelection(id, models))
    }

    @Test fun similarIdsAndMatchingNameDoNotReplaceSelection() {
        val models = parseModels("""{"data":[{"id":"$id:free","name":"$id"},{"id":"${id.uppercase()}"}]}""", true)
        val result = checkSelection(id, models)
        assertEquals(id, result?.id)
        assertTrue(result!!.message.contains("見つかりません"))
        assertNull(checkSelection("", models))
    }

    @Test fun failureAndIncompleteDataLeaveSelectionUnconfirmed() {
        for (body in listOf("invalid", "{}", """{"data":[]}""",
            """{"data":[{"id":"other"},{}]}""", """{"data":[{"id":123}]}""",
            """{"data":[{"id":" "}]}""", """{"data":[{"id":" $id"}]}""",
            """{"data":[{"id":"other"}],"has_more":true}""")) {
            assertTrue(body, runCatching { parseModels(body, true) }.isFailure)
        }
        for (models in listOf(null, emptyList<OpenRouterModel>())) {
            val result = checkSelection(id, models)
            assertEquals(id, result?.id)
            assertTrue(result!!.message.contains("未確認"))
        }
    }
}
