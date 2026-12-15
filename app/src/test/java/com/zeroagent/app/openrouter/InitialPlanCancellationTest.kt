package com.zeroagent.app.openrouter

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

class InitialPlanCancellationTest {
    private enum class Stop { HEADERS, BODY, BEFORE_PUBLICATION, NONE }

    @Test fun cancelBeforeHeaders() = exercise(Stop.HEADERS)
    @Test fun cancelDuringRead() = exercise(Stop.BODY)
    @Test fun cancelAfterBodyBeforeUiResumes() = exercise(Stop.BEFORE_PUBLICATION)
    @Test fun completeOnce() = exercise(Stop.NONE)

    private fun exercise(stop: Stop) = runBlocking {
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val calls = AtomicInteger()
        lateinit var call: Call
        fun pause() {
            blocked.countDown()
            // Deliberately allow a late response even after cancellation.
            check(release.await(10, TimeUnit.SECONDS))
        }
        val client = OpenRouterClient(OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            call = chain.call()
            val data = Buffer().writeUtf8("""{"choices":[{"message":{"content":"complete"},"finish_reason":"stop"}]}""")
            val source = object : ForwardingSource(data) {
                var first = true
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (first) {
                        first = false
                        return super.read(sink, 12)
                    }
                    if (stop == Stop.BODY) pause()
                    return super.read(sink, byteCount)
                }
                override fun close() {
                    super.close()
                    closed.countDown()
                }
            }
            if (stop == Stop.HEADERS || stop == Stop.BEFORE_PUBLICATION) pause()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(source.buffer().asResponseBody()).build()
        }.build())
        val published = mutableListOf<String>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            client.requestInitialPlan("fake", "fake/model", "test", "high") { published.add(it) }
        }
        // Hold the UI event loop until cancellation, including when IO has closed the body.
        try {
            when (stop) {
                Stop.HEADERS, Stop.BODY -> {
                    assertTrue(blocked.await(5, TimeUnit.SECONDS))
                    task.cancel()
                    assertTrue("HTTP call still active at $stop", call.isCanceled())
                }
                Stop.BEFORE_PUBLICATION -> {
                    // Force an actual suspension before permitting a fast in-memory response.
                    assertTrue(blocked.await(5, TimeUnit.SECONDS))
                    release.countDown()
                    assertTrue(closed.await(5, TimeUnit.SECONDS))
                    task.cancel()
                }
                Stop.NONE -> Unit
            }
        } finally {
            release.countDown()
        }
        withTimeout(5000) { task.join() }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertEquals(stop != Stop.NONE, task.isCancelled)
        assertEquals(if (stop == Stop.NONE) listOf("complete") else emptyList<String>(), published)
        assertEquals(1, calls.get())
    }
}
