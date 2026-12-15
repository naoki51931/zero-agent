package com.zeroagent.app.openrouter

import com.zeroagent.app.InitialPlanState
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanTransportTest {
    private enum class Scenario { DELAY, RESET, TIMEOUT, LENGTH }

    @Test fun delayedCompleteBody() = checkPlan(Scenario.DELAY)
    @Test fun disconnectedDuringBody() = checkPlan(Scenario.RESET)
    @Test fun noResponse() = checkPlan(Scenario.TIMEOUT)

    @Test fun truncatedDespiteCompleteBody() = checkPlan(Scenario.LENGTH)

    private fun checkPlan(scenario: Scenario) = runBlocking {
        val calls = AtomicInteger()
        val reading = CompletableDeferred<Unit>()
        val resume = java.util.concurrent.CountDownLatch(1)
        val client = OpenRouterClient(OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            assertEquals("POST", chain.request().method)
            if (scenario == Scenario.TIMEOUT) throw SocketTimeoutException("synthetic timeout")
            val reason = if (scenario == Scenario.LENGTH) "length" else "stop"
            val data = Buffer().writeUtf8("""{"choices":[{"message":{"content":"complete"},"finish_reason":"$reason"}]}""")
            val source = object : ForwardingSource(data) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!reading.isCompleted) {
                        val count = super.read(sink, minOf(38L, byteCount))
                        reading.complete(Unit)
                        return count
                    }
                    if (scenario == Scenario.RESET) throw SocketException("synthetic reset")
                    check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    return super.read(sink, byteCount)
                }
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(source.buffer().asResponseBody()).build()
        }.build())

        var saved = "previous"
        val accepted = mutableListOf<String>()
        val state = InitialPlanState()
        var status = ""
        val task = async {
            state.runRequest {
                status = client.requestInitialPlan("fake", "fake/model", "test", "high") {
                    saved = it
                    accepted.add(it)
                }
            }
        }
        if (scenario == Scenario.DELAY || scenario == Scenario.LENGTH) {
            try {
                withTimeout(5000) { reading.await() }
                assertEquals(true, state.waiting)
                state.runRequest { error("duplicate") }
                assertEquals("previous", saved)
                assertEquals(emptyList<String>(), accepted)
            } finally {
                resume.countDown()
            }
        }
        val success = scenario == Scenario.DELAY
        task.await()
        assertEquals(false, state.waiting)
        assertEquals(if (success) "PLAN READY" else "FAILED", status)
        assertEquals(1, calls.get())
        assertEquals(if (success) "complete" else "previous", saved)
        assertEquals(if (success) listOf("complete") else emptyList<String>(), accepted)
        assertEquals(scenario != Scenario.TIMEOUT, reading.isCompleted)
    }
}
