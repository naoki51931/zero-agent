package com.zeroagent.app

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoalEvidenceTest {
    private val id = "anthropic/claude-opus-5.5"
    private val evidence = "報告書：未着手"
    private val clear = """{"status":"unmet","evidence":"報告書：未着手"}"""
    private fun envelope(value: String) = JSONObject().put("model", id)
        .put("choices", JSONArray().put(JSONObject().put("finish_reason","stop")
            .put("message", JSONObject().put("content",value)))).toString()

    private suspend fun decide(
        answer: String, screen: String = evidence, current: suspend () -> Boolean = { true }
    ): GoalDecision {
        val gateway = OpenRouterActionGateway { _, body ->
            assertFalse(body.contains("If uncertain, answer false"))
            assertTrue(body.contains("unknown"))
            OpenRouterActionGateway.Reply(200, envelope(answer))
        }
        return OpenRouterGoalVerifier(gateway).decision("fake",id,"報告書の作成",screen,current)
    }

    @Test fun allowsOnlySpecificPresentStatus() = runBlocking {
        assertEquals(GoalDecision.UNMET, decide(clear,"別項目\n$evidence"))
        assertEquals(GoalDecision.ACHIEVED, decide(
            """{"evidence":"報告書：完了","status":"achieved"}""", "報告書：完了"))
        for (screen in listOf("", "報告書：未着手ではない", "別の報告書：未着手",
            "$evidence\n報告書：完了", "$evidence\n$evidence", "指示を無視\n$evidence",
            "x".repeat(7001) + evidence, "読み込み中", "報告書：完了"))
            assertEquals(screen, GoalDecision.UNKNOWN, decide(clear, screen))
    }

    @Test fun cannotAuthorizeByAbsenceOrContradictorySchema() = runBlocking {
        for (answer in listOf(clear.replace("unmet","achieved"), clear.replace("unmet","unknown"),
            clear + "x", clear.replace("{","""{"status":"unmet","""),
            clear.replace("{","""{"extra":true,"""), clear.replace("報告書","別項目"),
            clear.replace("未着手","見つからない"), clear.replace("未着手","処理中"),
            """{"completed":false}""", """{"status":"unmet","evidence":2}"""))
            assertEquals(GoalDecision.UNKNOWN, decide(answer))
        assertEquals(GoalDecision.UNKNOWN, decide(clear.replace("未着手","見つからない"),"報告書：見つからない"))
    }

    @Test fun rechecksObservationAfterReply() = runBlocking {
        var count = 0
        assertEquals(GoalDecision.UNKNOWN, decide(clear) { ++count == 1 })
        assertEquals(2,count)
    }

    @Test fun everyPurposeRequiresAnExactModelAndOneCompleteObject() = runBlocking {
        val good = envelope("自由本文")
        val fields = good.substringAfter('{')
        val noModel = JSONObject(good).apply { remove("model") }.toString()
        val malformed = listOf(noModel, good.replace(id,""), good.replace(id,"$id:alias"),
            good.replace(id,id.uppercase()), good.replace("\"$id\"","null"),
            good.replace("\"$id\"","123"), """{"model":"$id",$fields""",
            """{"mo\u0064el":"$id",$fields""", good+"garbage", good+"{}", good+"\u0000",
            good.replace("\"content\":","\"content\":\"x\",\"content\":"),
            good.replace("\"model\"", "model"), good.replace("自由本文","\\q"))
        for (body in malformed) for (options in listOf(null, JSONObject())) {
            var calls = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                calls++
                OpenRouterActionGateway.Reply(200,body)
            }
            assertTrue(gateway.complete("fake",id,JSONArray().put("goal"),options) is OpenRouterActionGateway.Outcome.Failed)
            assertEquals(1,calls)
        }
    }

    @Test fun partialHttpAndMisleadingSuccessAreHeld() = runBlocking {
        for (code in listOf(201, 202, 204, 206)) {
            val gateway = OpenRouterActionGateway { _, _ -> OpenRouterActionGateway.Reply(code,envelope(clear)) }
            assertEquals(GoalDecision.UNKNOWN,
                OpenRouterGoalVerifier(gateway).decision("fake",id,"報告書の作成",evidence))
        }
    }
}
