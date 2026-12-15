package com.zeroagent.app.openrouter

import java.net.SocketTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InitialPlanTest {
    private val request = Request.Builder().url("https://example.invalid/").build()
    private val calls = mutableListOf<FakeCall>()
    private val factory = Call.Factory { FakeCall(it).also(calls::add) }

    private class FakeCall(request: Request) : Call by OkHttpClient().newCall(request) {
        private lateinit var callback: Callback
        val enqueued get() = ::callback.isInitialized
        fun idleTimeout() = callback.onFailure(this, SocketTimeoutException("private"))

        // Each gap models one blocking read. Partial data never resets the overall budget.
        suspend fun readChunks(vararg gaps: Long) {
            val idle = planClient().readTimeoutMillis.toLong()
            for (gap in gaps) {
                delay(minOf(gap, idle))
                if (gap >= idle) return idleTimeout()
            }
            reply("slow")
        }
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun execute(): Response = error("Unexpected synchronous call")
        fun reply(value: String, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("private")
                .body("""{"choices":[{"message":{"content":"$value"}}]}""".toResponseBody()).build())
        }
    }

    @Test fun progressAllowsSlowSuccessButNotTenSecondsOfSilence() = runTest {
        assertEquals(10_000, planClient().readTimeoutMillis)
        val plan = InitialPlan(factory) { testScheduler.currentTime * 1_000_000 }
        val results = mutableListOf<PlanResult>()
        launch { results.add(plan.run { request }) }
        runCurrent()
        calls.single().readChunks(7_000, 7_000, 5_999)
        runCurrent()
        assertEquals(PlanResult.Success("slow"), results.single())
        assertFalse(calls.single().isCanceled())

        launch { results.add(plan.run { request }) }
        runCurrent()
        calls.last().readChunks(1_000, 10_000)
        runCurrent()
        assertEquals(PlanResult.Error.TIMEOUT, results.last())
        assertEquals(2, calls.size)
    }

    @Test fun stopDuringCallCreationNeverEnqueuesOrPublishes() = runTest {
        lateinit var job: Job
        val plan = InitialPlan(Call.Factory {
            factory.newCall(it).also { job.cancel() }
        })
        job = launch {
            plan.run { request }
            fail("Stopped before enqueue")
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(calls.single().isCanceled())
        assertFalse(calls.single().enqueued)
    }

    @Test fun deadlineCancelsAndLateReplyCannotReplaceNextPlan() = runTest {
        val plan = InitialPlan(factory) { testScheduler.currentTime * 1_000_000 }
        val results = mutableListOf<PlanResult>()
        launch { results.add(plan.run { request }) }
        runCurrent()
        val old = calls.single()
        launch { old.readChunks(7_000, 7_000, 7_000) }
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(calls.single().isCanceled())
        assertEquals(PlanResult.Error.TIMEOUT, results.single())
        assertTrue(PlanResult.Error.TIMEOUT.message.contains("時間切れ"))
        launch { results.add(plan.run { request }) }
        advanceTimeBy(500)
        calls.last().reply("new")
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(2, calls.size)
        assertEquals(listOf(PlanResult.Error.TIMEOUT, PlanResult.Success("new")), results)
    }

    @Test fun cancelDiscardsLateSuccess() = runTest {
        val job = launch {
            InitialPlan(factory).run { request }
            fail("Cancelled request returned")
        }
        runCurrent()
        job.cancel()
        assertTrue(calls.single().isCanceled())
        calls.single().reply("late")
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test fun elapsedDeadlineWinsEvenBeforeTimerDispatch() = runTest {
        var nanos = 0L
        val plan = InitialPlan(factory) { nanos }
        launch { assertEquals(PlanResult.Error.TIMEOUT, plan.run { request }) }
        runCurrent()
        calls.single().reply("late")
        nanos = 20_000_000_000L
        runCurrent()
    }

    @Test fun transportErrorsUseFixedMessagesWithoutRetry() = runTest {
        val plan = InitialPlan(factory)
        launch { assertEquals(PlanResult.Error.TIMEOUT, plan.run { request }) }
        runCurrent()
        calls.single().idleTimeout()
        runCurrent()
        launch { assertEquals(PlanResult.Error.TIMEOUT, plan.run { request }) }
        runCurrent()
        calls.last().reply("private", 408)
        runCurrent()
        for (code in listOf(402, 429)) {
            launch { assertEquals(PlanResult.Error.FAILED, plan.run { request }) }
            runCurrent()
            calls.last().reply("private", code)
            runCurrent()
        }
        assertEquals(4, calls.size)
    }
}
