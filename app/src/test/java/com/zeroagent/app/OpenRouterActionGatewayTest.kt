package com.zeroagent.app

import com.zeroagent.app.OpenRouterActionGateway.Failure
import com.zeroagent.app.OpenRouterActionGateway.Outcome
import com.zeroagent.app.OpenRouterActionGateway.Reply
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OpenRouterActionGatewayTest {
    @Test fun completionTextDoesNotExposeReportedUsage() = runBlocking {
        for (usage in listOf("{}", """{"total_tokens":13}""",
                """{"cost":0,"currency":"TST"}""",
                """{"cost":0.025,"currency":"TST","total_tokens":13}""",
                """{"cost":"invalid"}""")) {
            var sends = 0
            val gate = OpenRouterActionGateway { _, payload ->
                sends++
                assertEquals(setOf("model", "messages"), JSONObject(payload).keySet())
                Reply(200, JSONObject(response("proposal"))
                    .put("model", "fake/returned").put("usage", JSONObject(usage)).toString())
            }
            val outcome = gate.complete(key, "fake/requested", messages)
            assertEquals("proposal", (outcome as Outcome.Content).value)
            assertEquals(1, sends)
        }
    }

    private val model = "anthropic/claude-opus-5.5"
    private val key = "fake-key-not-a-credential"
    private val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "test"))
    private fun gateway(reply: Reply) = OpenRouterActionGateway { _, _ -> reply }
    private fun response(content: Any, finish: String = "stop") = JSONObject().put("choices", JSONArray()
        .put(JSONObject().put("finish_reason", finish).put("message", JSONObject().put("content", content)))).toString()

    @Test fun sendsConfiguredModelOnceWithoutFallback() = runBlocking {
        var attempts = 0
        val gate = OpenRouterActionGateway { sentKey, payload ->
            attempts++
            assertEquals(key, sentKey)
            assertEquals(model, JSONObject(payload).getString("model"))
            assertEquals(false, payload.contains(key))
            Reply(200, response("action json"))
        }
        assertEquals("action json", (gate.complete(key, model, messages) as Outcome.Content).value)
        assertEquals(1, attempts)
    }

    @Test fun statusesAreTypedWithoutEchoingBodyOrRetrying() = runBlocking {
        for ((code, failure) in listOf(401 to Failure.AUTHORIZATION, 403 to Failure.AUTHORIZATION,
            429 to Failure.RATE_LIMITED, 302 to Failure.HTTP, 500 to Failure.HTTP)) {
            var attempts = 0
            val gate = OpenRouterActionGateway { _, _ -> attempts++; Reply(code, key) }
            assertEquals(Outcome.Failed(failure), gate.complete(key, model, messages))
            assertEquals(1, attempts)
        }
    }

    @Test fun malformedEmptyTruncatedAndOversizedRepliesDoNotBecomeActions() = runBlocking {
        for ((reply, failure) in listOf(
            Reply(200, "{not-json") to Failure.INVALID_RESPONSE,
            Reply(200, response(JSONObject.NULL)) to Failure.EMPTY_RESPONSE,
            Reply(200, response("   ")) to Failure.EMPTY_RESPONSE,
            Reply(200, response("partial", "length")) to Failure.TRUNCATED,
            Reply(200, response("partial", "content_filter")) to Failure.UNSUPPORTED_FINISH,
            Reply(200, oversized = true) to Failure.OVERSIZED
        )) assertEquals(Outcome.Failed(failure), gateway(reply).complete(key, model, messages))
    }

    @Test fun unavailableAndTimeoutAreDistinctAndNeverRetried() = runBlocking {
        var attempts = 0
        assertEquals(Outcome.Failed(Failure.TIMEOUT),
            OpenRouterActionGateway { _, _ -> attempts++; throw SocketTimeoutException() }.complete(key, model, messages))
        assertEquals(Outcome.Failed(Failure.TRANSPORT),
            OpenRouterActionGateway { _, _ -> attempts++; throw IOException() }.complete(key, model, messages))
        assertEquals(2, attempts)
    }

    @Test fun invalidConfigurationDoesNotSend() = runBlocking {
        val gate = OpenRouterActionGateway { _, _ -> error("must not send") }
        assertEquals(Outcome.Failed(Failure.CONFIGURATION), gate.complete("", model, messages))
        assertEquals(Outcome.Failed(Failure.CONFIGURATION), gate.complete(key, "https://example.org", messages))
    }

    @Test fun cancellationIsNotConvertedToFailure() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                OpenRouterActionGateway { _, _ -> throw CancellationException() }.complete(key, model, messages)
            }
        }
    }
}
