package com.zeroagent.app

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class StopResultTest {
    private fun reply(content: String) = OpenRouterActionGateway.Reply(200,
        JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
            JSONObject().put("content", content)))).toString())

    @Test fun stopBeforeSend() = runBlocking {
        var sends = 0
        val gateway = OpenRouterActionGateway { _, _ -> sends++; reply("action") }
        launch {
            cancel()
            gateway.complete("fake", "fake/model", JSONArray().put("page"))
        }.join()
        assertEquals(0, sends)
    }

    @Test fun stopAtCompletionDiscardsActionAndGoal() = runBlocking {
        val effects = mutableListOf<String>()
        var sends = 0
        for (value in listOf("action", """{"completed":true}""", """{"completed":false}""", "io")) {
            val gateway = OpenRouterActionGateway { _, _ ->
                sends++
                currentCoroutineContext().cancel()
                if (value == "io") throw java.io.IOException()
                reply(value)
            }
            launch {
                if (value == "action") {
                    if (gateway.complete("fake", "fake/model", JSONArray().put("page"))
                        is OpenRouterActionGateway.Outcome.Content) effects.add("execute")
                } else if (OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page")) {
                    effects.add("success")
                } else {
                    effects.add("suggest")
                    gateway.complete("fake", "fake/model", JSONArray().put("page"))
                }
            }.join()
        }
        assertEquals(emptyList<String>(), effects)
        assertEquals(4, sends)
    }
}
