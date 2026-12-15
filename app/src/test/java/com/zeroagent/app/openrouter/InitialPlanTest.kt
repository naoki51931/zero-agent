package com.zeroagent.app.openrouter

import java.net.SocketTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
        lateinit var callback: Callback
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun execute(): Response = error("Unexpected synchronous call")
        fun reply(value: String, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("private")
                .body("""{"choices":[{"message":{"content":"$value"}}]}""".toResponseBody()).build())
        }
    }

    @Test fun deadlineCancelsAndLateReplyCannotReplaceNextPlan() = runTest {
        val plan = InitialPlan(factory) { testScheduler.currentTime * 1_000_000 }
        val results = mutableListOf<PlanResult>()
        launch { results.add(plan.run { request }) }
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(calls.single().isCanceled())
        assertEquals(PlanResult.Error.TIMEOUT, results.single())
        assertTrue(PlanResult.Error.TIMEOUT.message.contains("時間切れ"))
        launch { results.add(plan.run { request }) }
        advanceTimeBy(9_999)
        calls.last().reply("new")
        runCurrent()
        calls.first().reply("late")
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
        nanos = 10_000_000_000L
        runCurrent()
    }

    @Test fun transportErrorsUseFixedMessagesWithoutRetry() = runTest {
        val plan = InitialPlan(factory)
        launch { assertEquals(PlanResult.Error.TIMEOUT, plan.run { request }) }
        runCurrent()
        calls.single().apply { callback.onFailure(this, SocketTimeoutException("private")) }
        runCurrent()
        for (code in listOf(402, 429)) {
            launch { assertEquals(PlanResult.Error.FAILED, plan.run { request }) }
            runCurrent()
            calls.last().reply("private", code)
            runCurrent()
        }
        assertEquals(3, calls.size)
    }
}
