package com.zeroagent.app

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class XSearchPageEvidenceTest {
    @Test fun oneWriteBeforeOneAttemptEvenOnFailure() = runBlocking {
        for (limit in listOf(null, ScreenshotLimit.DENIED, ScreenshotLimit.FAILED, ScreenshotLimit.INTERVAL)) {
            val calls = mutableListOf<String>()
            val result = XSearchPageEvidence.collect(35, { true }, { calls.add("write") }, {
                calls.add("capture")
                limit
            })
            assertEquals(limit, result)
            assertEquals(listOf("write", "capture"), calls)
        }
    }

    @Test fun unsupportedNeverInvokesCapture() = runBlocking {
        var writes = 0
        assertEquals(ScreenshotLimit.UNSUPPORTED,
            XSearchPageEvidence.collect(29, { true }, { writes++ }, { error("unexpected") }))
        assertEquals(1, writes)
    }

    @Test fun invalidationBeforeWriteBeforeCaptureAndAfterCapture() = runBlocking {
        for (stop in 1..3) {
            var checks = 0
            var writes = 0
            var attempts = 0
            val result = XSearchPageEvidence.collect(35, { ++checks < stop }, { writes++ }, { attempts++; null })
            assertEquals(ScreenshotLimit.STALE, result)
            assertEquals(if (stop == 1) 0 else 1, writes)
            assertEquals(if (stop == 3) 1 else 0, attempts)
        }
    }

    @Test fun exceptionsTimeoutAndCancellationStayDistinct() = runBlocking {
        var writes = 0
        suspend fun runOnce(action: suspend () -> ScreenshotLimit?) =
            XSearchPageEvidence.collect(35, { true }, { writes++ }, action, 100)
        assertEquals(ScreenshotLimit.DENIED, runOnce { throw SecurityException() })
        assertEquals(ScreenshotLimit.FAILED, runOnce { error("storage") })
        assertEquals(ScreenshotLimit.TIMEOUT, runOnce { awaitCancellation() })
        try {
            runOnce { throw CancellationException("stop") }
            fail("cancelled operation returned")
        } catch (_: CancellationException) {
            assertEquals(4, writes)
        }
    }

    @Test fun onlyCurrentSuccessfulOptInCallsFakeReviewer() = runBlocking {
        for (failure in listOf(null) + ScreenshotLimit.values().toList()) {
            for (enabled in listOf(false, true)) {
                val calls = mutableListOf<String>()
                val result = XSearchPageEvidence.finish(failure, Unit, { true }, { enabled },
                    record = { calls.add("local") }, review = { calls.add("fakeNetwork") })
                assertEquals(failure, result)
                val expected = when {
                    failure != null -> emptyList()
                    enabled -> listOf("local", "fakeNetwork")
                    else -> listOf("local")
                }
                assertEquals(expected, calls)
            }
        }
    }

    @Test fun missingImageStopAndChangedObservationNeverCallReviewer() = runBlocking {
        var active = true
        var reviews = 0
        suspend fun finish(image: Unit?, record: () -> Unit) =
            XSearchPageEvidence.finish(image = image, limit = null, current = { active },
                enabled = { true }, record = { record() }, review = { reviews++ })
        assertEquals(ScreenshotLimit.FAILED, finish(null) { fail() })
        assertEquals(ScreenshotLimit.STALE, finish(Unit) { active = false })
        assertEquals(ScreenshotLimit.STALE, finish(Unit) { fail() })
        assertEquals(0, reviews)
    }

    @Test fun cancellationDuringLocalWriteStopsBeforeFakeNetwork() = runBlocking {
        var reviews = 0
        val job = launch {
            XSearchPageEvidence.finish(null, Unit, { true }, { true },
                record = { cancel() }, review = { reviews++ })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0, reviews)
    }
}
