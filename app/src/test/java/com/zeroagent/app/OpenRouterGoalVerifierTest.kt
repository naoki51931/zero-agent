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
            .verify("mock-key", "anthropic/claude-opus-5.5", "Find results", "Results visible")

    private fun reply(content: String, finish: String = "stop") =
        OpenRouterActionGateway.Reply(200, JSONObject().put("choices", JSONArray().put(
            JSONObject().put("finish_reason", finish)
                .put("message", JSONObject().put("content", content))
        )).toString())

    @Test fun confirmsOnlyExactBooleanAndSendsOnce() = runBlocking {
        var calls = 0
        assertTrue(verify { _, payload ->
            calls++
            assertEquals("anthropic/claude-opus-5.5", JSONObject(payload).getString("model"))
            reply("\n { \"completed\" : true } \t")
        })
        assertEquals(1, calls)
        assertFalse(verify { _, _ -> reply(""" { "completed" : false } """) })
        for (text in listOf(
            """{"completed":false,"extra":1}""", """{"completed":"true"}""",
            """{completed:true}""", """{"completed":true,"completed":false}""",
            """{"completed":true,"extra":1}""", """{"completed":true,}""",
            """prose {"completed":true}""", """{"completed":true} extra""",
            """{"completed":true""", " " 
        )) assertStops { _, _ -> reply(text) }
    }

    private suspend fun assertStops(transport: OpenRouterActionGateway.Transport) {
        var calls = 0
        try {
            verify { key, payload ->
                calls++
                transport.send(key, payload)
            }
            fail("Even false would allow a follow-up proposal")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("未確認"))
        }
        assertEquals(1, calls)
    }

    @Test fun stopsBeforeReplanningOnInconclusiveVerification() = runBlocking {
        assertStops { _, _ -> reply("""{"completed":true}""", "length") }
        assertStops { _, _ -> OpenRouterActionGateway.Reply(200, "{") }
        for (status in listOf(401, 402, 429, 503)) {
            assertStops { _, _ -> OpenRouterActionGateway.Reply(status) }
        }
        assertStops { _, _ -> throw SocketTimeoutException() }
        assertStops { _, _ -> throw IOException() }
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
