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
        for (text in listOf(
            """{"completed":false}""", """{"completed":"true"}""",
            """{completed:true}""", """{"completed":true,"completed":false}""",
            """{"completed":true,"extra":1}""", """{"completed":true,}""",
            """prose {"completed":true}""", """{"completed":true} extra""",
            """{"completed":true""", " " 
        )) assertFalse(text, verify { _, _ -> reply(text) })
    }

    @Test fun failsClosedOnMalformedTruncatedHttpAndTransportErrors() = runBlocking {
        var calls = 0
        assertFalse(verify { _, _ -> calls++; reply("""{"completed":true}""", "length") })
        assertFalse(verify { _, _ -> calls++; OpenRouterActionGateway.Reply(200, "{") })
        assertFalse(verify { _, _ -> calls++; OpenRouterActionGateway.Reply(429) })
        assertFalse(verify { _, _ -> calls++; throw SocketTimeoutException() })
        assertFalse(verify { _, _ -> calls++; throw IOException() })
        assertEquals(5, calls)
    }

    @Test fun rateLimitStopsBeforeProposal() = runBlocking {
        var sends = 0
        val gateway = OpenRouterActionGateway { _, _ ->
            sends++
            OpenRouterActionGateway.Reply(429, "private")
        }
        val failure = runCatching {
            if (!OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page")) {
                gateway.complete("fake", "fake/model", JSONArray().put("page"))
            }
        }.exceptionOrNull()
        assertEquals(1, sends)
        assertTrue(failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("429"))
    }

    @Test fun insufficientCreditsStopsBeforeAnotherRequest() {
        var calls = 0
        val failure = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                verify { _, _ ->
                    calls++
                    OpenRouterActionGateway.Reply(402, reply("""{"completed":true}""").body)
                }
            }
        }
        assertEquals(1, calls)
        val message = failure.message.orEmpty()
        assertTrue(message.contains("クレジット不足") && message.contains("残高"))
        assertFalse(message.contains("mock-key") || message.contains("completed"))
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
