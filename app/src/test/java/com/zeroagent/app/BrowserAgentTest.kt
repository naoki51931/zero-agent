package com.zeroagent.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BrowserAgentTest {
    private val selector = """[data-za-id="3"]"""
    private fun sample() = JSONObject().put("type", "fill").put("selector", selector)
        .put("value", "例").put("explanation", "検索欄")

    @Test fun preservesActionsAndStop() {
        val value = "例".repeat(300)
        assertEquals(BrowserAction("fill", selector, value, "検索欄"),
            BrowserAgent.parseSuggestion(sample().put("value", value).toString()))
        val click = sample().put("type", "click").apply { remove("value") }
        assertEquals(BrowserAction("click", selector, "", "検索欄"),
            BrowserAgent.parseSuggestion("```json\n$click\n```"))
        assertEquals(BrowserAction("none", "", "", "停止"),
            BrowserAgent.parseSuggestion("""{"type":"none","explanation":"停止"}"""))
    }

    @Test fun acceptsOnlyOneCompleteResponseThroughSuggest() = runBlocking {
        val expected = BrowserAction("fill", selector, "例", "検索欄")
        for (tag in listOf("json", "JSON", "JsOn", "")) {
            val content = "```$tag\r\n${sample()}\r\n```"
            val gateway = OpenRouterActionGateway { _, _ ->
                OpenRouterActionGateway.Reply(200,
                    """{"choices":[{"message":{"content":${JSONObject.quote(content)}}}]}""")
            }
            assertEquals(expected, BrowserAgent.suggest("fake", "test/test", "例", "仮画面", gateway))
        }
    }

    @Test fun explanationRemainsDisplayOnly() {
        for (type in listOf("click", "fill")) {
            for (explanation in listOf(null, "", " ", "検索欄", 12)) {
                val obj = sample().put("type", type).put("explanation", explanation)
                assertEquals(BrowserAction(type, selector, "例", explanation?.toString().orEmpty()),
                    BrowserAgent.parseSuggestion(obj.toString()))
            }
        }
    }

    @Test fun rejectsInvalidFieldsAndContainers() {
        fun reject(text: String) {
            assertThrows(IllegalArgumentException::class.java) { BrowserAgent.parseSuggestion(text) }
        }
        for (key in listOf("type", "selector", "value")) {
            reject(sample().apply { remove(key) }.toString())
            for (bad in listOf(JSONObject.NULL, 12, false, JSONObject(), " ")) {
                reject(sample().put(key, bad).toString())
            }
        }
        reject(sample().put("type", "unsupported").toString())
        reject(sample().put("selector", "sample").toString())
        reject(sample().put("value", "例".repeat(301)).toString())
        val fence = "```JSON\n${sample()}\n```"
        reject("$fence\n$fence")
        reject("説明\n$fence")
        reject("$fence\n説明")
        reject("説明 ${sample()}")
        reject("```text\n${sample()}\n```")
        reject("```JSON\n[${sample()}]\n```")
        reject("```JSON\n${sample()} ${sample()}\n```")
        reject("[${sample()}]")
        reject("${sample()} ${sample()}")
    }

    @Test fun invalidSuggestionNeverReachesConsumer() {
        var requests = 0
        val received = mutableListOf<BrowserAction>()
        fun propose(content: String) {
            val gateway = OpenRouterActionGateway { _, _ ->
                requests++
                OpenRouterActionGateway.Reply(200,
                    """{"choices":[{"message":{"content":${JSONObject.quote(content)}}}]}""")
            }
            runBlocking {
                val action = BrowserAgent.suggest("fake", "test/test", "例", "仮画面", gateway)
                if (action.type != "none") received.add(action)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { propose(sample().put("value", false).toString()) }
        propose("""{"type":"none"}""")
        assertEquals(0, received.size)
        propose(sample().toString())
        assertEquals(1, received.size)
        assertEquals(3, requests)
    }
}
