package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import com.zeroagent.app.openrouter.PlanGateway
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlanSubmissionTest {
    private val key = "fake-secret-123"
    private val model = "vendor/selected:variant"
    private fun envelope(value: String) =
        """{"choices":[{"message":{"content":${JSONObject.quote(value)}},"finish_reason":"stop"}]}"""

    private fun client(fake: Interceptor) = OpenRouterClient(
        PlanGateway(OkHttpOpenRouterActionTransport(planRequest = true, interceptor = fake))
    )

    private fun Interceptor.Chain.reply(code: Int, text: String) = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_1_1).code(code).message("fake")
        .header("Location", "https://invalid.invalid/").body(text.toResponseBody()).build()

    @Test fun bothRequestsPreserveTextAndReasoningWithoutUsage() = runBlocking {
        val long = "企画 ".repeat(18000)
        val goals = listOf("目的", followupGoal("目的", long, " 追記 "))
        assertEquals("目的\n\n前回の企画・AIの質問:\n" + long.take(6000) +
            "\n\nユーザーからの回答・追加指示:\n追記\n\n上記の回答を踏まえて、具体的な次のアクションを含む更新版企画を作成してください。", goals[1])
        val requests = mutableListOf<Request>()
        val api = client { requests.add(it.request()); it.reply(200, envelope(long)) }
        assertTrue(requests.isEmpty())
        goals.forEachIndexed { index, goal ->
            assertEquals(long, api.createPlan(" $key ", model, goal, "medium"))
            assertEquals(index + 1, requests.size)
            val request = requests[index]
            assertEquals("https://openrouter.ai/api/v1/chat/completions", request.url.toString())
            assertEquals("POST", request.method)
            assertEquals("Bearer $key", request.header("Authorization"))
            assertEquals("Zero Agent Android", request.header("X-Title"))
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            assertEquals(3, body.length())
            assertEquals(model, body.getString("model"))
            assertEquals("medium", body.getJSONObject("reasoning").getString("effort"))
            val messages = body.getJSONArray("messages")
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertEquals("user", messages.getJSONObject(1).getString("role"))
            assertEquals("ZERO AGENTで達成したい目的: $goal", messages.getJSONObject(1).getString("content"))
        }
    }

    @Test fun failureDoesNotReplaceDisplayOrSaveOrRetry() = runBlocking {
        val raw = "raw-error-$key"
        val good = envelope("案")
        val cases = listOf(402, 429, 307, 503, -1, -2, -3).map { it to raw } +
            listOf("", raw, "{}", envelope(" "), envelope(raw), good + "x",
                good.replace("stop", "length"), good.replace("\"案\"", "42"),
                good.replace("{\"choices", "{\"error\":true,\"choices"),
                envelope("あ".repeat(65000))).map { 200 to it }
        for ((code, body) in cases) {
            for (update in listOf(false, true)) {
                var sends = 0
                val api = client {
                    sends++
                    when (code) {
                        -1 -> throw IOException(raw)
                        -2 -> throw SocketTimeoutException(raw)
                        -3 -> it.reply(200, good).newBuilder().body(object : ResponseBody() {
                            override fun contentType(): MediaType? = null
                            override fun contentLength() = good.toByteArray().size + 1L
                            override fun source() = Buffer().writeUtf8(good)
                        }).build()
                        else -> it.reply(code, body)
                    }
                }
                var display = "前案"
                var draft = "追記"
                val saved = mutableListOf<String>()
                var failures = 0
                coroutineScope {
                    PlanSubmission().start(this, {
                        try {
                            api.createPlan(key, model, if (update) followupGoal("目的", display, draft) else "目的")
                        } catch (e: Exception) {
                            assertFalse(e.stackTraceToString().contains(key))
                            throw e
                        }
                    }, { failures++ }) {
                        saved.add(it)
                        display = it
                        draft = ""
                    }
                }
                assertEquals(1, sends)
                assertEquals(1, failures)
                assertEquals("前案", display)
                assertEquals("追記", draft)
                assertTrue(saved.isEmpty())
            }
        }
    }

    @Test fun cancellationReachesPendingHttpCall() = runBlocking {
        val entered = CompletableDeferred<Call>()
        val release = java.util.concurrent.CountDownLatch(1)
        var sends = 0
        val api = client {
            sends++
            entered.complete(it.call())
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            it.reply(200, envelope("late"))
        }
        val submission = PlanSubmission()
        submission.start(this, { api.createPlan(key, model, "目的") }, { fail() }) { fail() }
        try {
            val call = withTimeout(5000) { entered.await() }
            submission.cancel()
            assertTrue(call.isCanceled())
            assertEquals(1, sends)
        } finally {
            release.countDown()
        }
    }

    @Test fun lateFakeModelAndDoubleTapCannotCommitOverNewPlan() = runBlocking {
        val submission = PlanSubmission()
        val delayed = CompletableDeferred<String>()
        var sends = 0
        val saved = mutableListOf<String>()
        fun click(answer: suspend () -> String) = submission.start(this, {
            sends++
            answer()
        }, { fail() }) { saved.add(it) }
        click { withContext(NonCancellable) { delayed.await() } }
        click { "duplicate" }
        yield()
        assertEquals(1, sends)
        submission.cancel()
        click { "新案" }
        yield()
        delayed.complete("古い案")
        yield()
        assertEquals(listOf("新案"), saved)
        assertEquals(2, sends)
        click { "before dispatch" }
        submission.cancel()
        yield()
        assertEquals(2, sends)
    }
}
