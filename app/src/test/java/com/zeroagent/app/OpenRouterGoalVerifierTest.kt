package com.zeroagent.app

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OpenRouterGoalVerifierTest {
    private suspend fun verify(transport: OpenRouterActionGateway.Transport) =
        OpenRouterGoalVerifier(OpenRouterActionGateway(transport))
            .decision("mock-key", "anthropic/claude-opus-5.5", "Find results", "Results: complete")

    private fun reply(content: String, finish: String = "stop") =
        OpenRouterActionGateway.Reply(200, JSONObject().put("model","anthropic/claude-opus-5.5").put("choices", JSONArray().put(
            JSONObject().put("finish_reason", finish)
                .put("message", JSONObject().put("content", content))
        )).toString())

    @Test fun requiresQuotedStatusAndRetiresLegacyBooleans() = runBlocking {
        var calls = 0
        assertEquals(GoalDecision.ACHIEVED, verify { _, payload ->
            calls++
            assertEquals("anthropic/claude-opus-5.5", JSONObject(payload).getString("model"))
            reply("""{"status":"achieved","evidence":"Results: complete"}""")
        })
        assertEquals(1, calls)
        for (text in listOf(
            """{"completed":true}""", """{"completed":false}""", """{"completed":"true"}""",
            """{completed:true}""", """{"completed":true,"completed":false}""",
            """{"completed":true,"extra":1}""", """{"completed":true,}""",
            """prose {"completed":true}""", """{"completed":true} extra""",
            """{"completed":true""", " " 
        )) assertEquals(text, GoalDecision.UNKNOWN, verify { _, _ -> reply(text) })
    }

    @Test fun failsClosedOnMalformedTruncatedHttpAndTransportErrors() = runBlocking {
        var calls = 0
        assertEquals(GoalDecision.UNKNOWN, verify { _, _ -> calls++; reply("""{"completed":true}""", "length") })
        assertEquals(GoalDecision.UNKNOWN, verify { _, _ -> calls++; OpenRouterActionGateway.Reply(200, "{") })
        assertEquals(GoalDecision.UNKNOWN, verify { _, _ -> calls++; OpenRouterActionGateway.Reply(429) })
        assertEquals(GoalDecision.UNKNOWN, verify { _, _ -> calls++; throw SocketTimeoutException() })
        assertEquals(GoalDecision.UNKNOWN, verify { _, _ -> calls++; throw IOException() })
        assertEquals(5, calls)
    }

    @Test fun cancellationPropagatesWithoutRetry() = runBlocking {
        val cancellation = CancellationException("stopped")
        var calls = 0
        try {
            verify { _, _ -> calls++; throw cancellation }
            fail("Cancellation must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertEquals(1, calls)
    }
}
