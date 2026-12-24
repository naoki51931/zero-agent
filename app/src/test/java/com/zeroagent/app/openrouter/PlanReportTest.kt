package com.zeroagent.app.openrouter

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PlanReportTest {
    private fun reply(cost: String) =
        """{"model":"fake","usage":{"cost":$cost},"choices":[{"message":{"content":"plan"}}]}"""

    private val calls = AtomicInteger()
    private val ui = mutableListOf<PlanReport>()

    private fun screen(respond: (Int, JSONObject) -> Pair<Int, String>): PlanScreen {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
            assertFalse(body.has("usage"))
            assertEquals("fake", body.getString("model"))
            assertEquals("low", body.getJSONObject("reasoning").getString("effort"))
            val (code, text) = respond(calls.incrementAndGet(), body)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(text.toResponseBody()).build()
        }.build()
        return PlanScreen(OpenRouterClient(http)) { ui.add(it) }
    }

    private suspend fun PlanScreen.start() = initial("fixture", "fake", "goal", "low")
    private suspend fun PlanScreen.update() = followup("fixture", "fake", "goal", "low", "plan", "answer")

    @Test fun bothButtonsAndFailures() = runBlocking {
        val plans = screen { n, body ->
            when (n) {
                1 -> 200 to reply("0.12345678901234567891")
                2 -> {
                    val content = body.getJSONArray("messages").getJSONObject(1).getString("content")
                    assertTrue(content.contains("plan") && content.contains("answer"))
                    200 to reply("0")
                }
                3 -> 200 to """{"model":"fake","usage":{"cost":1e-9,"currency":"USD"}}"""
                4 -> 429 to reply("0")
                5 -> throw IOException("offline")
                6 -> 200 to reply("null")
                else -> error("unexpected call")
            }
        }
        assertEquals("plan", plans.start())
        assertEquals(PlanReport(PlanKind.INITIAL, "0.12345678901234567891 credits"), ui.last())
        assertEquals("plan", plans.update())
        assertEquals(PlanReport(PlanKind.FOLLOWUP), ui[2])
        assertTrue(ui.last().message.contains("追加回答") && ui.last().message.contains("0 credits"))
        assertTrue(runCatching { plans.update() }.isFailure)
        assertEquals("0.000000001 USD", ui.last().amount)
        assertTrue(runCatching { plans.start() }.exceptionOrNull()?.message.orEmpty().contains("429"))
        assertNull(ui.last().amount)
        assertTrue(runCatching { plans.update() }.exceptionOrNull() is IOException)
        assertNull(ui.last().amount)
        assertEquals("plan", plans.start())
        assertNull(ui.last().amount)
        assertEquals(6, calls.get())
    }

    @Test fun unknownIsNeverZero() {
        for (bad in listOf("null", "true", "{}", "\"0\"", "-1", "-0", "NaN", "Infinity",
            "1e999999", "1e-999999", "0".repeat(90), "0,\"cost\":1", "0,\"currency\":\"JPY\"")) {
            assertNull(bad, planAmount(reply(bad), "fake"))
        }
        assertNull(planAmount(reply("0"), "other"))
        assertNull(planAmount(reply("0").dropLast(1), "fake"))
        assertNull(planAmount("""{"model":"fake","usage":{"total_cost":0}}""", "fake"))
        assertNull(planAmount("""{"usage":{"cost":0}}""", "fake"))
    }

    @Test fun lateResponses() = runBlocking {
        for (action in listOf("clear", "cancel", "replace")) {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val plans = screen { _, body ->
                if (!body.toString().contains("answer")) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    200 to reply("0")
                } else 200 to reply("2")
            }
            val old = launch(start = CoroutineStart.UNDISPATCHED) { plans.start() }
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                when (action) {
                    "clear" -> plans.clear()
                    "cancel" -> old.cancel()
                    else -> plans.update()
                }
            } finally {
                release.countDown()
            }
            old.join()
            if (action == "replace") assertEquals(PlanReport(PlanKind.FOLLOWUP, "2 credits"), ui.last())
            else assertEquals(PlanReport(), ui.last())
        }
        assertEquals(4, calls.get())
    }
}
