package com.zeroagent.app

import com.zeroagent.app.OpenRouterActionGateway.Reply
import com.zeroagent.app.TaskChargeContract.Quote
import com.zeroagent.app.TaskChargeContract.State
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskChargeContractTest {
    private fun usd(n: Long) = Charge("USD", n)
    private fun answer(done: Boolean) = Reply(200,
        JSONObject().put("choices", JSONArray().put(JSONObject().put("message",
            JSONObject().put("content", """{"completed":$done}""")))).toString())

    private class Stop : RuntimeException()

    // A synthetic final receipt travels separately from the model response.
    private inner class Fixture(
        val limit: Charge?, val maximum: Charge = usd(5),
        val receipt: Charge? = null, val expires: Long = 11,
        val guaranteed: Boolean = true, val http: suspend () -> Reply
    ) {
        val book = TaskChargeContract { 10L }
        val task = limit?.let { checkNotNull(book.start(it)) }
        val sends = AtomicInteger()
        var display = "待機"
        var saved = "旧記録"
        private val gateway = OpenRouterActionGateway { _, payload ->
            assertEquals("fake/model", JSONObject(payload).getString("model"))
            currentCoroutineContext().ensureActive()
            val quote = task?.let { Quote(it, payload, maximum, expires, guaranteed) }
            if (quote != null && !book.admit(quote.task, payload, quote)) throw Stop()
            var finalCost: Charge? = null
            try {
                sends.incrementAndGet()
                val reply = http()
                currentCoroutineContext().ensureActive()
                if (reply.code == 200) finalCost = receipt
                reply
            } finally {
                if (quote != null && !book.finish(quote, finalCost)) display = "請求保留"
            }
        }

        suspend fun verify() = OpenRouterGoalVerifier(gateway)
            .verify("fixture", "fake/model", "goal", "visible")

        // Mirror ChromeAssistService.analyze with a live token. Fake UI and proposal
        // messages, real verifier and both real completion calls. No Android service.
        suspend fun step() {
            try {
                val done = verify()
                if (book.snapshot().blocked) return
                if (done) {
                    display = "達成"
                    return
                }
                val result = gateway.complete("fixture", "fake/model",
                    JSONArray().put(JSONObject().put("content", "proposal")))
                if (book.snapshot().blocked) return
                if (result is OpenRouterActionGateway.Outcome.Content &&
                    result.value == """{"type":"none"}""") {
                    display = "操作なし"
                    saved = "none"
                } else display = "提案失敗"
            } catch (_: Stop) {
                display = if (book.snapshot().blocked) "請求保留" else "送信拒否"
            }
        }
    }

    @Test fun strictAmounts() {
        for (v in listOf(null, false, 0, 0.0, "-1", "+1", "00", " 1", "1.0", "1e2",
            "9223372036854775808")) assertNull(Charge.parse("USD", v))
        assertEquals(usd(0), Charge.parse("USD", "0"))
        assertTrue(runCatching { usd(-1) }.isFailure)
        assertTrue(runCatching { Charge("", 0) }.isFailure)
    }

    @Test fun compareCurrentBranchAndQuarantine() = runBlocking {
        val cases = listOf<suspend () -> Reply>(
            { throw IOException() }, { throw SocketTimeoutException() },
            { Reply(429) }, { Reply(402) }, { Reply(200, "{") }, { answer(false) }
        )
        for (response in cases) {
            val baseline = Fixture(null, http = response)
            baseline.step()
            assertEquals(2, baseline.sends.get())
            val guarded = Fixture(usd(10), http = response)
            guarded.step()
            guarded.step()
            assertEquals(1, guarded.sends.get())
            assertEquals(State(0, 5, true), guarded.book.snapshot())
            assertEquals("請求保留", guarded.display)
            assertEquals("旧記録", guarded.saved)
            assertNull(guarded.book.start(usd(10)))
        }
    }

    @Test fun boundaryAndInvalidEvidence() = runBlocking {
        for (f in listOf(
            Fixture(usd(4)) { answer(true) },
            Fixture(usd(5), expires = 10) { answer(true) },
            Fixture(usd(5), guaranteed = false) { answer(true) },
            Fixture(usd(5), Charge("JPY", 1)) { answer(true) }
        )) {
            f.step()
            assertEquals(0, f.sends.get())
            assertEquals("送信拒否", f.display)
            assertEquals("旧記録", f.saved)
        }
        for (cost in listOf(Charge("JPY", 0), usd(6), null)) {
            val f = Fixture(usd(10), receipt = cost) { answer(true) }
            f.step()
            assertEquals(State(0, 5, true), f.book.snapshot())
            assertEquals("請求保留", f.display)
        }
        val zero = Fixture(usd(0), usd(0), usd(0)) { answer(true) }
        zero.step()
        assertEquals(1, zero.sends.get())
        assertEquals("達成", zero.display)
        assertNotNull(zero.book.start(usd(0)))
    }

    @Test fun successiveRequests() = runBlocking {
        for (budget in 9L..10L) {
            var first = true
            val f = Fixture(usd(budget), receipt = usd(5)) {
                if (first) {
                    first = false
                    answer(false)
                } else Reply(200, """{"choices":[{"message":{"content":"{\"type\":\"none\"}"}}]}""")
            }
            f.step()
            val allowed = budget == 10L
            assertEquals(if (allowed) 2 else 1, f.sends.get())
            assertEquals(if (allowed) "none" else "旧記録", f.saved)
            assertEquals(if (allowed) "操作なし" else "送信拒否", f.display)
            assertEquals(State(if (allowed) 10L else 5L, 0, false), f.book.snapshot())
        }
    }

    @Test fun concurrentDispatchAndDelayedCancellation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val f = Fixture(usd(Long.MAX_VALUE), usd(Long.MAX_VALUE), usd(0)) {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            answer(true)
        }
        val job = launch(Dispatchers.Default) { f.step() }
        entered.await()
        try {
            assertNull(f.book.start(usd(1)))
            List(16) { async(Dispatchers.Default) {
                try { f.verify(); fail() } catch (_: Stop) { }
            } }.awaitAll()
            job.cancel()
        } finally {
            release.complete(Unit)
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, f.sends.get())
        assertEquals(State(0, Long.MAX_VALUE, true), f.book.snapshot())
        assertEquals("旧記録", f.saved)
        assertEquals("請求保留", f.display)
        assertNull(f.book.start(usd(10)))
    }

    @Test fun singleUseAndStaleCallbacks() {
        val book = TaskChargeContract { 1L }
        val task = checkNotNull(book.start(usd(10)))
        val q = Quote(task, "body", usd(5), 2, true)
        val other = Quote(task, "body", usd(5), 2, true)
        assertFalse(book.admit(task, "body", null))
        assertFalse(book.admit(task, "changed", q))
        assertTrue(book.admit(task, "body", q))
        assertTrue(book.admit(task, "body", other))
        assertFalse(book.finish(q, null))
        assertFalse(book.finish(q, usd(0)))
        assertTrue(book.finish(other, usd(2)))
        assertFalse(book.finish(other, usd(2)))
        assertEquals(State(2, 5, true), book.snapshot())
    }
}
