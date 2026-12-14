package com.zeroagent.app

import java.time.Instant
import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class RateLimitTest {
    private val now = Instant.parse("2026-12-14T12:00:00Z")

    @Test fun onlyBoundedUnambiguousHintsReachBothMessages() = runBlocking {
        val cases = listOf(
            listOf("45") to 45L,
            listOf("86400") to 86400L,
            listOf("Mon, 14 Dec 2026 12:01:00 GMT") to 60L,
            listOf("Mon, 14 Dec 2026 11:59:00 GMT") to null,
            listOf("Tue, 14 Dec 2026 12:01:00 GMT") to null,
            listOf("Mon, 31 Feb 2026 12:01:00 GMT") to null,
            listOf("30", "40") to null,
            emptyList<String>() to null
        ) + listOf("", "0", "-1", "+5", "1.5", "86401", "9".repeat(100), "private")
            .map { listOf(it) to null }
        for ((headers, expected) in cases) {
            val delay = retryDelay(headers, now)
            assertEquals(expected, delay)
            var sends = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                sends++
                OpenRouterActionGateway.Reply(429, "private", retryAfterSeconds = delay)
            }
            val result = gateway.complete("fake", "fake/model", JSONArray().put("page"))
                as OpenRouterActionGateway.Outcome.Failed
            assertEquals(OpenRouterActionGateway.Failure.RATE_LIMITED, result.reason)
            val message = assertThrows(IllegalStateException::class.java) { result.stop() }.message.orEmpty()
            assertEquals(1, sends)
            assertTrue(message.contains("レート制限（HTTP 429）"))
            assertTrue(message.contains("自動再試行は行いません"))
            assertFalse(message.contains("private"))
            if (expected == null) {
                assertTrue(message.contains("時間をおいて"))
                assertFalse(message.contains("秒後"))
            } else assertTrue(message.contains("約${expected}秒後"))
            val goal = runCatching {
                OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page")
            }.exceptionOrNull()
            assertEquals(message, goal?.message)
            assertEquals(2, sends) // Two independent user requests.
        }
    }

    @Test fun retryHeaderCannotReclassifyCredits() = runBlocking {
        var sends = 0
        val gateway = OpenRouterActionGateway { _, _ ->
            sends++
            OpenRouterActionGateway.Reply(402, "429", retryAfterSeconds = 10)
        }
        val result = gateway.complete("fake", "fake/model", JSONArray().put("page"))
            as OpenRouterActionGateway.Outcome.Failed
        assertEquals(OpenRouterActionGateway.Failure.INSUFFICIENT_CREDITS, result.reason)
        assertNull(result.retryAfterSeconds)
        assertEquals(1, sends)
    }

    @Test fun stopWinsOverLate429() = runBlocking {
        var sends = 0
        var cancelled = 0
        val gateway = OpenRouterActionGateway { _, _ ->
            sends++
            currentCoroutineContext().cancel()
            OpenRouterActionGateway.Reply(429, retryAfterSeconds = 10)
        }
        for (goal in listOf(false, true)) {
            launch {
                try {
                    if (goal) OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page")
                    else gateway.complete("fake", "fake/model", JSONArray().put("page"))
                    fail("Late result was accepted")
                } catch (e: CancellationException) {
                    cancelled++
                    throw e
                }
            }.join()
        }
        assertEquals(2, cancelled)
        assertEquals(2, sends)
    }
}
