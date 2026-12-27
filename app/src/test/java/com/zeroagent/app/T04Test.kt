package com.zeroagent.app

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class T04Test {
    private val model = "anthropic/claude-opus-5.5"

    private fun response() = JSONObject().put("model", model).put("choices", JSONArray().put(
        JSONObject().put("finish_reason", "stop").put("message",
            JSONObject().put("content", """{"completed":false}"""))))

    @Test fun unknownNeverAuthorizesNextAction() = runBlocking {
        val incomplete = response()
        incomplete.getJSONArray("choices").getJSONObject(0).remove("finish_reason")
        for (reply in listOf(
            OpenRouterActionGateway.Reply(402),
            OpenRouterActionGateway.Reply(200, incomplete.toString()),
            OpenRouterActionGateway.Reply(200, response().put("error", "fake").toString()),
            OpenRouterActionGateway.Reply(200, response().put("model", "sample/wrong").toString())
        )) {
            var calls = 0
            val verifier = OpenRouterGoalVerifier(OpenRouterActionGateway { _, _ -> calls++; reply })
            assertEquals(GoalDecision.UNKNOWN, verifier.decision("fictional", model, "goal", "screen"))
            assertEquals(1, calls)
        }
    }

    @Test fun legacyFalseIsUnknownAndPlanningOptionsSurvive() = runBlocking {
        val gateway = OpenRouterActionGateway { _, payload ->
            val body = JSONObject(payload)
            assertEquals(model, body.getString("model"))
            assertFalse(payload.contains("fictional"))
            if (body.has("reasoning")) assertEquals("high", body.getJSONObject("reasoning").getString("effort"))
            else assertEquals(2, body.getJSONArray("messages").length())
            OpenRouterActionGateway.Reply(200, response().toString())
        }
        assertEquals(GoalDecision.UNKNOWN, OpenRouterGoalVerifier(gateway).decision("fictional", model, "goal", "screen"))
        assertTrue(gateway.complete("fictional", model, JSONArray().put("goal"),
            JSONObject().put("effort", "high")) is OpenRouterActionGateway.Outcome.Content)
    }
}
