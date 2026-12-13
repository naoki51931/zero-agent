package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Outcome
import com.zeroagent.app.XResultRecovery.Signal
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class XResultRecoveryTest {
    @Test fun transientObservationsCanSettleToMatchingResults() = runBlocking {
        val observations = listOf(Signal.PENDING, Signal.PENDING, Signal.RESULTS).iterator()
        var waits = 0
        assertEquals(Outcome.RESULTS, XResultRecovery.observe({ true }, { waits++ }, { observations.next() }))
        assertEquals(3, waits)
    }

    @Test fun explicitNoResultsEndsWithoutAnotherObservation() = runBlocking {
        var reads = 0
        assertEquals(Outcome.EMPTY, XResultRecovery.observe({ true }, {}, { reads++; Signal.EMPTY }))
        assertEquals(1, reads)
    }

    @Test fun blockedAndForeignWindowStopImmediately() = runBlocking {
        for ((signal, outcome) in listOf(Signal.BLOCKED to Outcome.BLOCKED, Signal.WRONG_WINDOW to Outcome.WRONG_WINDOW)) {
            var reads = 0
            assertEquals(outcome, XResultRecovery.observe({ true }, {}, { reads++; signal }))
            assertEquals(1, reads)
        }
    }

    @Test fun timeoutIsBoundedAndOnlyReobserves() = runBlocking {
        var reads = 0
        var waitedMs = 0L
        assertEquals(Outcome.TIMED_OUT, XResultRecovery.observe({ true }, { waitedMs += it }, { reads++; Signal.PENDING }))
        assertEquals(XResultRecovery.MAX_OBSERVATIONS, reads)
        assertEquals(XResultRecovery.MAX_OBSERVATIONS * XResultRecovery.INTERVAL_MS, waitedMs)
    }

    @Test fun cancellationBeforeOrDuringWaitNeverReads() = runBlocking {
        var reads = 0
        var waits = 0
        assertEquals(Outcome.CANCELLED, XResultRecovery.observe({ false }, { waits++ }, { reads++; Signal.RESULTS }))
        assertEquals(0, waits)
        var active = true
        assertEquals(Outcome.CANCELLED, XResultRecovery.observe({ active }, { waits++; active = false }, { reads++; Signal.RESULTS }))
        assertEquals(1, waits)
        assertEquals(0, reads)
    }

    @Test fun coroutineCancellationIsNotSwallowed() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                XResultRecovery.observe({ true }, { throw CancellationException("test") }, { error("must not observe") })
            }
        }
    }
}
