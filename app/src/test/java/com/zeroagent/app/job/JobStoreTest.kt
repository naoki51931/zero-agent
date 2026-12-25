package com.zeroagent.app.job

import com.zeroagent.app.job.JobStore.*
import com.zeroagent.app.job.JobStore.Change.*
import com.zeroagent.app.job.JobStore.Phase.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class JobStoreTest {
    private enum class Fault { NONE, BEFORE, LOST, AFTER, DISCONNECT, READ }
    private class Fake : Slot {
        var disk: Record? = Record(1, 4, null)
        var fault = Fault.NONE
        var capacity = 48
        var fenced = false
        var beforeCas: (() -> Unit)? = null
        var writes = 0
        var race: CyclicBarrier? = null

        @Synchronized override fun read(): Record? {
            if (fault == Fault.READ) error("read")
            return if (fenced) null else disk
        }

        override fun compareAndSet(expected: Record, replacement: Record): Write {
            race?.await(5, TimeUnit.SECONDS)
            return synchronized(this) {
                writes++
                val hook = beforeCas
                beforeCas = null
                hook?.invoke()
                if (fenced) return Write.FAILED
                if (expected != disk) return Write.CONFLICT
                if (capacity < replacement.size || fault == Fault.BEFORE || fault == Fault.LOST) {
                    if (expected.state?.pending != true) fenced = true
                    return if (fault == Fault.LOST) Write.UNKNOWN else Write.FAILED
                }
                disk = replacement
                when (fault) {
                    Fault.AFTER -> Write.UNKNOWN
                    Fault.DISCONNECT -> error("disconnect")
                    else -> Write.COMMITTED
                }
            }
        }
    }

    private val slot = Fake()
    private fun open(finding: Finding = Finding.UNKNOWN) =
        JobStore(slot) { Proof(it, it.state, finding) }
    private fun state() = (open().read() as Read.Snapshot).state!!
    private fun start(old: State? = null, risk: Risk = Risk.PAID) =
        open().start(old, Route.DEDICATED, risk)
    private fun ready(risk: Risk = Risk.PAID): State {
        assertEquals(SAVED, start(risk = risk))
        return state()
    }
    private fun pending(): State {
        assertEquals(SAVED, open().mark(ready()))
        return state()
    }

    @Test fun separateReceiptAndResultEvenAfterStop() {
        val p = pending()
        assertEquals(REJECTED, open(Finding.VERIFIED).reconcile(p))
        assertEquals(SAVED, open(Finding.ACCEPTED).reconcile(p))
        assertEquals(REJECTED, open(Finding.NOT_ACCEPTED).reconcile(state()))
        assertEquals(SAVED, open().interrupt(state(), STOPPED))
        assertEquals(REJECTED, start(state()))
        assertEquals(MANUAL, open().reconcile(state()))
        assertEquals(SAVED, open(Finding.VERIFIED).reconcile(state()))
        assertEquals(Outcome.VERIFIED, state().outcome)
        assertEquals(STOPPED, state().phase)
        assertEquals(SAVED, start(state()))
        assertEquals(REJECTED, open().mark(p))
    }

    @Test fun cancellationKeepsEveryRiskUntilDefinitiveRejection() {
        for (risk in Risk.entries) {
            val old = slot.disk!!.state
            assertEquals(SAVED, start(old, risk))
            assertEquals(SAVED, open().mark(state()))
            assertEquals(SAVED, open().interrupt(state(), CANCELLED))
            assertEquals(REJECTED, open().mark(state()))
            assertEquals(REJECTED, open().interrupt(state(), ACTIVE))
            assertEquals(REJECTED, start(state()))
            assertEquals(SAVED, open(Finding.NOT_ACCEPTED).reconcile(state()))
            assertEquals(Outcome.NOT_ACCEPTED, state().outcome)
        }
    }

    @Test fun pauseResumeInvalidatesOldSnapshotWithoutClockOrPermit() {
        val old = ready()
        assertEquals(REJECTED, start(old))
        assertEquals(REJECTED, open(Finding.ACCEPTED).reconcile(old))
        assertEquals(SAVED, open().interrupt(old, PAUSED))
        assertEquals(REJECTED, open().mark(state()))
        assertEquals(SAVED, open().interrupt(state(), ACTIVE))
        assertEquals(REJECTED, open().mark(old))
        assertEquals(SAVED, open().mark(state()))
        assertEquals(SAVED, open().interrupt(state(), PAUSED))
        assertEquals(REJECTED, open().interrupt(state(), ACTIVE))
    }

    @Test fun concurrentStartsAndMarkers() {
        val pool = Executors.newFixedThreadPool(2)
        fun race(action: () -> Change) {
            slot.race = CyclicBarrier(2)
            val results = List(2) { pool.submit<Change> { action() } }.map { it.get(8, TimeUnit.SECONDS) }
            assertEquals(listOf(SAVED, REJECTED), results.sorted())
        }
        try {
            race { start() }
            val s = state()
            race { open().mark(s) }
            assertTrue(state().pending)
        } finally { pool.shutdownNow() }
    }

    @Test fun exactBindingAndNoReusedProof() {
        val p = pending()
        for (wrong in listOf(p.copy(job = 2), p.copy(generation = 2), p.copy(operation = 2),
            p.copy(request = 3), p.copy(version = 1), p.copy(route = Route.GENERIC),
            p.copy(risk = Risk.LOCAL))) {
            assertEquals(REJECTED, open().interrupt(wrong, STOPPED))
            assertEquals(REJECTED, JobStore(slot) { Proof(it, wrong, Finding.NOT_ACCEPTED) }.reconcile(p))
        }
        val stale = Proof(Probe(p), p, Finding.NOT_ACCEPTED)
        assertEquals(REJECTED, JobStore(slot) { stale }.reconcile(p))
        assertEquals(MANUAL, JobStore(slot) { error("offline") }.reconcile(p))
        assertEquals(p, state())
    }

    @Test fun failedMarkerCannotBeRetried() {
        val s = ready()
        slot.fault = Fault.BEFORE
        assertEquals(MANUAL, open().mark(s))
        slot.fault = Fault.NONE
        assertEquals(s, slot.disk!!.state)
        assertEquals(MANUAL, open().mark(s))
        assertEquals(MANUAL, start())
    }

    @Test fun ambiguousWithoutCommitIsFenced() {
        val s = ready()
        slot.fault = Fault.LOST
        assertEquals(MANUAL, open().mark(s))
        assertEquals(Read.Manual, open().read())
    }

    @Test fun lostAcknowledgementAndDisconnectRetainMarker() {
        for (fault in listOf(Fault.AFTER, Fault.DISCONNECT)) {
            val s = stateOrStart()
            slot.fault = fault
            assertEquals(MANUAL, open().mark(s))
            slot.fault = Fault.NONE
            assertTrue(state().pending)
            assertEquals(REJECTED, open().mark(state()))
            assertEquals(MANUAL, open().reconcile(state()))
            assertEquals(REJECTED, start(state()))
            assertEquals(SAVED, open(Finding.NOT_ACCEPTED).reconcile(state()))
            assertEquals(SAVED, open().interrupt(state(), STOPPED))
        }
    }

    private fun stateOrStart(): State {
        assertEquals(SAVED, start(slot.disk!!.state))
        return state()
    }

    @Test fun failedResolutionRequiresFreshObservation() {
        val p = pending()
        lateinit var cached: Proof
        slot.fault = Fault.BEFORE
        assertEquals(MANUAL, JobStore(slot) {
            Proof(it, p, Finding.NOT_ACCEPTED).also { proof -> cached = proof }
        }.reconcile(p))
        slot.fault = Fault.NONE
        assertEquals(REJECTED, JobStore(slot) { cached }.reconcile(p))
        assertEquals(p, state())
        assertEquals(SAVED, open(Finding.NOT_ACCEPTED).reconcile(p))
    }

    @Test fun invalidOrMissingNeverMeansFresh() {
        val p = pending()
        val good = slot.disk!!
        slot.fault = Fault.READ
        assertEquals(MANUAL, start())
        slot.fault = Fault.NONE
        for (bad in listOf(null, good.copy(schema = 0), good.copy(schema = 2),
            good.copy(size = 47), good.copy(size = 49), good.copy(size = Int.MAX_VALUE),
            good.copy(state = null), good.copy(state = p.copy(version = 0)),
            good.copy(state = p.copy(outcome = Outcome.VERIFIED)))) {
            slot.disk = bad
            assertEquals(MANUAL, start())
            assertEquals(MANUAL, open().mark(p))
            assertEquals(bad, slot.disk)
        }
    }

    @Test fun exactCapacityAndVersionExhaustion() {
        val p = pending()
        slot.capacity = 47
        assertEquals(MANUAL, open().interrupt(p, STOPPED))
        assertEquals(p, state())
        slot.capacity = 48
        assertEquals(SAVED, open().interrupt(p, STOPPED))
        slot.disk = slot.disk!!.copy(state = state().copy(version = Long.MAX_VALUE))
        assertEquals(MANUAL, open(Finding.NOT_ACCEPTED).reconcile(state()))
        assertTrue(state().pending)
    }

    @Test fun stopDuringObservationWinsCas() {
        val pending = pending()
        val verifier = JobStore(slot) {
            assertEquals(SAVED, open().interrupt(pending, STOPPED))
            Proof(it, pending, Finding.NOT_ACCEPTED)
        }
        assertEquals(REJECTED, verifier.reconcile(pending))
        assertTrue(state().pending)
        assertEquals(STOPPED, state().phase)
    }

    @Test fun knownRestoreCannotReplaceLiveSlot() {
        val backup = slot.disk
        val pending = pending()
        // Simulate the adapter detecting restore provenance before decoding.
        slot.fenced = true
        assertEquals(MANUAL, start(backup!!.state))
        assertEquals(MANUAL, open(Finding.NOT_ACCEPTED).reconcile(pending))
        assertEquals(pending, slot.disk!!.state)
    }

    @Test fun identicalTickAndReusedEpochCannotReviveOldChallenge() {
        val p = pending()
        val byTime = mutableMapOf<Pair<Long, Long>, Proof>()
        fun sample(epoch: Long, tick: Long) = JobStore(slot) {
            byTime.getOrPut(epoch to tick) { Proof(it, it.state, Finding.NOT_ACCEPTED) }
        }.reconcile(p)
        slot.fault = Fault.LOST
        assertEquals(MANUAL, sample(1, 100))
        slot.fault = Fault.NONE
        assertEquals(REJECTED, sample(1, 100))
        assertEquals(p, state())
    }
    @Test fun terminalAndWriterInBothOrders() {
        for (end in listOf(STOPPED, CANCELLED)) for (first in listOf(true, false)) {
            for (outcome in Outcome.entries) {
                slot.disk = Record(1, 4, null)
                when (outcome) {
                    Outcome.READY, Outcome.UNCERTAIN -> ready()
                    Outcome.VERIFIED -> assertEquals(SAVED, open(Finding.ACCEPTED).reconcile(pending()))
                    else -> pending()
                }
                val old = state()
                fun writer() = when (outcome) {
                    Outcome.READY -> open().interrupt(old, PAUSED)
                    Outcome.UNCERTAIN -> open().mark(old)
                    Outcome.ACCEPTED -> open(Finding.ACCEPTED).reconcile(old)
                    Outcome.NOT_ACCEPTED -> open(Finding.NOT_ACCEPTED).reconcile(old)
                    Outcome.VERIFIED -> open(Finding.VERIFIED).reconcile(old)
                }
                if (first) {
                    slot.beforeCas = { assertEquals(SAVED, open().interrupt(old, end)) }
                    assertEquals(REJECTED, writer())
                } else {
                    slot.beforeCas = { assertEquals(SAVED, writer()) }
                    assertEquals(SAVED, open().interrupt(old, end))
                }
                val restored = Fake().apply { disk = slot.disk!!.copy(state = state().copy()) }
                val reopened = JobStore(restored) { null }
                val saved = old.copy(phase = end, outcome = if (first) old.outcome else outcome,
                    version = old.version + if (first) 1 else 2)
                assertEquals(Read.Snapshot(saved), reopened.read())
                if (saved.pending) assertEquals(REJECTED, reopened.start(saved, saved.route, saved.risk))
            }
        }
    }

    @Test fun cancelDominatesEvenWithTwoCompetingRequests() {
        for (first in listOf(STOPPED, CANCELLED)) {
            slot.disk = Record(1, 4, null)
            val p = pending()
            slot.beforeCas = { assertEquals(SAVED, open().interrupt(p, first)) }
            assertEquals(SAVED, open().interrupt(p, if (first == STOPPED) CANCELLED else STOPPED))
            val terminal = state()
            assertEquals(CANCELLED, terminal.phase)
            val writes = slot.writes
            assertEquals(SAVED, open().interrupt(p, STOPPED))
            assertEquals(SAVED, open().interrupt(p, CANCELLED))
            assertEquals(writes, slot.writes)
            assertEquals(terminal, state())
            assertTrue(terminal.pending)
        }
    }

    @Test fun newGenerationDuringCasCannotInheritOldIntent() {
        val old = ready()
        slot.beforeCas = {
            assertEquals(SAVED, open().interrupt(old, STOPPED))
            assertEquals(SAVED, start(state()))
        }
        assertEquals(REJECTED, open().interrupt(old, CANCELLED))
        val fresh = state()
        assertEquals(REJECTED, open().interrupt(old, STOPPED))
        assertEquals(REJECTED, open().interrupt(old, CANCELLED))
        assertEquals(ACTIVE, fresh.phase)
        assertNotEquals(old.generation, fresh.generation)
        assertEquals(fresh, state())
    }

    @Test fun onlyBoundTerminalIntentCanFollowNewerVersion() {
        val old = ready()
        assertEquals(SAVED, open().interrupt(old, PAUSED))
        val paused = state()
        assertEquals(SAVED, open().interrupt(paused, ACTIVE))
        assertEquals(REJECTED, open().interrupt(old, PAUSED))
        for (wrong in listOf(old.copy(job = 2), old.copy(generation = 2), old.copy(request = 3),
            old.copy(operation = 2), old.copy(route = Route.GENERIC), old.copy(risk = Risk.UNKNOWN),
            state().copy(version = 4), state().copy(phase = PAUSED))) {
            assertEquals(REJECTED, open().interrupt(wrong, STOPPED))
        }
        assertEquals(SAVED, open().interrupt(state(), PAUSED))
        assertEquals(REJECTED, open().interrupt(paused, ACTIVE))
        assertEquals(SAVED, open().interrupt(old, STOPPED))
        val stopped = state()
        assertEquals(SAVED, open().interrupt(old, STOPPED))
        assertEquals(stopped, state())
    }

    @Test fun noRetryOnFaultEvenAfterKnownConflict() {
        for (fault in Fault.entries.filter { it != Fault.NONE }) {
            slot.disk = Record(1, 4, null)
            val old = ready()
            val writes = slot.writes
            slot.beforeCas = {
                assertEquals(SAVED, open().mark(old))
                slot.fault = fault
            }
            assertEquals(MANUAL, open().interrupt(old, STOPPED))
            assertEquals(writes + if (fault == Fault.READ) 2 else 3, slot.writes)
            slot.fault = Fault.NONE
            assertTrue(state().pending)
            assertEquals(if (fault == Fault.AFTER || fault == Fault.DISCONNECT) STOPPED else ACTIVE,
                state().phase)
        }
    }

    @Test fun conflictBudgetAndLastPossibleVersion() {
        fun churn(left: Int) {
            if (left == 0) return
            slot.beforeCas = {
                val s = state()
                assertEquals(SAVED, open().interrupt(s, if (s.phase == ACTIVE) PAUSED else ACTIVE))
                churn(left - 1)
            }
        }
        val old = ready()
        val writes = slot.writes
        churn(4)
        assertEquals(MANUAL, open().interrupt(old, STOPPED))
        assertEquals(writes + 6, slot.writes)
        assertEquals(PAUSED, state().phase)
        churn(2)
        assertEquals(SAVED, open().interrupt(old, STOPPED))
        assertEquals(STOPPED, state().phase)
        slot.disk = slot.disk!!.copy(state = old.copy(version = Long.MAX_VALUE - 1))
        assertEquals(SAVED, open().interrupt(old, STOPPED))
        assertEquals(Long.MAX_VALUE, state().version)
        assertEquals(SAVED, open().interrupt(old, STOPPED))
        assertEquals(MANUAL, open().interrupt(old, CANCELLED))
    }
}
