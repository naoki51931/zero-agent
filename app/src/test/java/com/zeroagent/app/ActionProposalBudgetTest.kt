package com.zeroagent.app

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ActionProposalBudgetTest {
    private val bounds = ProposalBounds(1_000_000, 500_000, 2, 6)
    private val ledger = FakeProposalLedger(10)

    @Test fun unitsAndCombinedCeiling() {
        assertEquals(Estimate(5.toBigInteger()), bounds.estimate())
        assertEquals(Estimate(1.toBigInteger()), ProposalBounds(1, 1, 1, 1).estimate())
        assertEquals(Estimate(6.toBigInteger()), bounds.copy(inputTokens = 1_000_001).estimate())
        val max = Long.MAX_VALUE
        assertFalse(FakeProposalLedger(max).reserve("huge", ProposalBounds(max, max, max, max)))
    }

    @Test fun missingOrInvalidEvidenceNeverReserves() {
        for (bad in listOf(null, 0L, -1L)) {
            for (invalid in listOf(bounds.copy(inputRate = bad), bounds.copy(outputRate = bad),
                    bounds.copy(inputTokens = bad), bounds.copy(outputTokens = bad))) {
                assertFalse(ledger.reserve("a", invalid))
            }
        }
        assertEquals(0.toBigInteger(), ledger.heldMicros)
        assertFalse(FakeProposalLedger(0).reserve("a", bounds))
    }

    @Test fun concurrentReservationsShareOneLimit() {
        val start = CountDownLatch(1)
        val attempts = (1..8).map { id ->
            FutureTask<Boolean> {
                start.await()
                ledger.reserve(id.toString(), bounds)
            }.also { task -> thread { task.run() } }
        }
        start.countDown()
        assertEquals(2, attempts.count { it.get() })
        assertEquals(10.toBigInteger(), ledger.heldMicros)
        assertEquals(0.toBigInteger(), ledger.confirmedMicros)
        assertTrue(FakeProposalLedger(10).reserve("1", bounds))
    }

    @Test fun cancellationReleasesOnlyUnsentHoldOnce() {
        assertTrue(ledger.reserve("a", bounds))
        assertFalse(ledger.reserve("a", bounds))
        assertFalse(ledger.settle("a", ConfirmedCharge(1)))
        assertTrue(ledger.cancelBeforeSend("a"))
        assertFalse(ledger.cancelBeforeSend("a"))
        assertFalse(ledger.reserve("a", bounds))
        assertFalse(ledger.markSent("a"))
        assertEquals(0.toBigInteger(), ledger.heldMicros)
    }

    @Test fun uncertaintyBlocksEvenPreviouslyReservedWorkUntilExplicitReconciliation() {
        assertTrue(ledger.reserve("a", bounds))
        assertTrue(ledger.reserve("b", bounds))
        assertTrue(ledger.markSent("a"))
        assertFalse(ledger.settle("a", null))
        assertFalse(ledger.settle("a", ConfirmedCharge(-1)))
        assertFalse(ledger.markSent("a"))
        assertFalse(ledger.markSent("b"))
        assertFalse(ledger.cancelBeforeSend("a"))
        assertTrue(ledger.cancelBeforeSend("b"))
        assertFalse(ledger.reserve("c", bounds))
        assertEquals(5.toBigInteger(), ledger.heldMicros)
        assertEquals(0.toBigInteger(), ledger.confirmedMicros)
        assertTrue(ledger.settle("a", ConfirmedCharge(3)))
        assertFalse(ledger.settle("a", ConfirmedCharge(3)))
        assertFalse(ledger.reserve("a", bounds))
        assertEquals(3.toBigInteger(), ledger.confirmedMicros)
        assertEquals(0.toBigInteger(), ledger.heldMicros)
        assertTrue(ledger.reserve("c", bounds))
        assertFalse(ledger.reserve("d", bounds))
    }

    @Test fun overrunIsRecordedInFullAndBlocksFurtherWork() {
        assertTrue(ledger.reserve("a", bounds))
        assertTrue(ledger.reserve("b", bounds))
        assertTrue(ledger.markSent("a"))
        assertTrue(ledger.settle("a", ConfirmedCharge(Long.MAX_VALUE)))
        assertEquals(Long.MAX_VALUE.toBigInteger(), ledger.confirmedMicros)
        assertFalse(ledger.markSent("b"))
        assertFalse(ledger.reserve("c", bounds))
    }
}
