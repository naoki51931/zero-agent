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
}
