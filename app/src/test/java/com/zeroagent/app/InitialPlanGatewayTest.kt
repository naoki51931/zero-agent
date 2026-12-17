package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import java.io.EOFException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

class InitialPlanGatewayTest {
    private val args = listOf("fixture", "demo", "架空の目的", "sample")
    private val old = InitialPlanDisplay("旧本文", "旧題", listOf("旧手順"))
    private val good = """{"choices":[{"message":{"content":"  架空案\n1. 架空の資料を整理する  "}}]}"""

    private fun interruptedBody() = object : ForwardingSource(Buffer().writeUtf8(good.dropLast(1))) {
        override fun read(sink: Buffer, byteCount: Long): Long {
            val count = super.read(sink, byteCount)
            if (count == -1L) throw EOFException("fixture")
            return count
        }
    }.buffer().asResponseBody()

    private fun exercise(body: String? = good, code: Int = 200, failure: Exception? = null,
                         expected: String = "FAILED") {
        var calls = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (failure != null) throw failure
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("fixture").code(code).body(body?.toResponseBody() ?: interruptedBody()).build()
        }.build()
        val client = OpenRouterClient(http)
        val inputs = mutableListOf<List<String>>()
        val gateway = InitialPlanGateway { key, model, goal, effort ->
            inputs.add(listOf(key, model, goal, effort))
            client.createInitialPlan(key, model, goal, effort)
        }
        var shown = old
        var commits = 0
        val states = mutableListOf<String>()
        assertTrue(inputs.isEmpty())
        assertEquals(0, calls)
        try {
            runBlocking {
                gateway.onClick(args[0], args[1], args[2], args[3], { states.add(it) }) {
                    commits++
                    shown = it
                }
            }
            assertNotEquals("CANCELLED", expected)
        } catch (e: CancellationException) {
            assertEquals("CANCELLED", expected)
        }
        assertEquals(listOf(args), inputs)
        assertEquals(1, calls)
        assertEquals(listOf("PLANNING", expected), states)
        if (expected == "PLAN READY") {
            assertEquals(1, commits)
            assertEquals(InitialPlanDisplay("  架空案\n1. 架空の資料を整理する  ", "架空案",
                listOf("架空の資料を整理する")), shown)
        } else {
            assertEquals(0, commits)
            assertSame(old, shown)
        }
    }

    private fun withFinishReason(json: String) =
        good.replace("""{"message"""", """{"finish_reason":$json,"message"""")

    @Test fun validTextOnly() {
        exercise(expected = "PLAN READY")
        exercise(withFinishReason("null"), expected = "PLAN READY")
        exercise(withFinishReason("\"stop\""), expected = "PLAN READY")
    }

    @Test fun rejectsOtherExplicitFinishReasons() {
        for (reason in listOf("content_filter", "tool_calls", "function_call", "error", "unknown", "", "STOP", " stop ", "null")) {
            exercise(withFinishReason("\"$reason\""))
        }
    }

    @Test fun rejectsNonStringFinishReasons() {
        for (value in listOf("1", "true", "{}", "[]")) {
            exercise(withFinishReason(value))
        }
    }

    @Test fun invalidContent() {
        for (value in listOf("\"\"", "\"　 \\n\"", "null", "false", "1", "[]", "{}")) {
            exercise("""{"choices":[{"message":{"content":$value}}]}""")
        }
    }

    @Test fun incompleteOrInvalidEnvelope() {
        for (body in listOf("", "{}", "[]", """{"choices":[]}""", good.dropLast(1), good + "{}",
            good + "//tail", good + "\u0000", withFinishReason("\"length\""))) {
            exercise(body)
        }
    }

    @Test fun failedRequest() {
        exercise(code = 503)
        exercise(body = null)
        exercise(failure = EOFException())
    }

    @Test fun cancellationPropagates() {
        exercise(failure = CancellationException("fixture"), expected = "CANCELLED")
    }
}
