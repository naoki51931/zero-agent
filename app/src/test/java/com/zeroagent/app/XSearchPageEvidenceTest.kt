package com.zeroagent.app

import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XSearchPageEvidenceTest {
    @Test fun screenshotUnavailableDoesNotPreventVerifiedText() = runBlocking {
        val order = mutableListOf<String>()
        val result = XSearchPageEvidence.collect(
            { true }, { order.add("text"); 1 }, { order.add("capture"); null as String? }
        )
        assertEquals(listOf("text", "capture"), order)
        assertEquals(1, result?.text)
        assertNull(result?.image)
    }

    @Test fun screenshotExceptionKeepsTextAndReportsFailure() = runBlocking {
        val errors = mutableListOf<Exception>()
        val result = XSearchPageEvidence.collect<Int, String>(
            { true }, { 1 }, { throw IOException("fixture") }, { errors.add(it); Unit }
        )
        assertEquals(1, result?.text)
        assertNull(result?.image)
        assertEquals(1, errors.size)
    }

    @Test fun staleResultOrNewWindowDoesNotDispatchActions() = runBlocking {
        assertNull(XSearchPageEvidence.collect<Int, String>(
            { false }, { error("stale text") }, { error("stale capture") }
        ))
        var current = true
        val saved = XSearchPageEvidence.collect<Int, String>(
            { current }, { current = false; 1 }, { error("stale capture") }
        )
        assertEquals(1, saved?.text)
        assertNull(saved?.image)
    }

    @Test fun screenshotCancellationPropagates() = runBlocking {
        val cancelled = CancellationException("fixture")
        val failure = runCatching {
            XSearchPageEvidence.collect<Int, String>({ true }, { 1 }, { throw cancelled })
        }.exceptionOrNull()
        assertSame(cancelled, failure)
    }
}
