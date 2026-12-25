package com.zeroagent.app.audit

import com.zeroagent.app.audit.AuditLogger.*
import com.zeroagent.app.audit.AuditLogger.Event.*
import com.zeroagent.app.audit.AuditLogger.Status
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS

class AuditLoggerTest {
    private class Memory : Journal {
        val rows = mutableListOf<Row>()
        var write = Write.APPENDED
        var isolates = 0
        var quarantineResult: () -> Boolean = { true }
        var hook: () -> Unit = {}
        override fun append(row: Row): Write {
            hook()
            if (row.sequence != rows.size + 1) return Write.CORRUPT
            if (write == Write.APPENDED || write == Write.UNKNOWN) rows.add(row)
            return write
        }
        override fun quarantine(): Boolean {
            isolates++
            return quarantineResult()
        }
    }

    private val memory = Memory()
    private var time = 1L
    private val logger = AuditLogger(memory) { time }
    private val ticket = logger.begin(Scope.JOB, Action.FILL)!!
    private fun append(vararg events: Event) {
        events.forEach { assertEquals(Status.RECORDED, logger.record(ticket, it)) }
    }

    @Test fun timeline() {
        append(OBSERVED, ALLOWED, SENT, ACCEPTED)
        assertNull(logger.begin(Scope.OPERATION, Action.FILL))
        assertFalse(memory.rows.any { it.event.stage == Stage.RESULT })
        time++
        append(VERIFIED)
        val next = logger.begin(Scope.OPERATION, Action.CLICK)!!
        assertEquals(Status.RECORDED, logger.record(next, OBSERVED))
        assertEquals(listOf(1,1,1,1,2,3), memory.rows.map { it.observation })
        assertEquals(listOf(1,1,1,1,1,2), memory.rows.map { it.operation })
        assertEquals(listOf(1L,1L,1L,1L,2L,2L), memory.rows.map { it.tick })
        assertEquals((1..6).toList(), memory.rows.map { it.sequence })
        assertNull(logger.gap())
    }

    @Test fun replayAndOrder() {
        assertEquals(Status.ORDER, logger.record(ticket, VERIFIED))
        append(OBSERVED, ALLOWED)
        assertEquals(Status.CONFLICT, logger.record(ticket, DENIED))
        append(SENT, UNKNOWN)
        assertEquals(Status.ORDER, logger.record(ticket, ACCEPTED))
        assertEquals(Status.DUPLICATE, logger.record(ticket, SENT))
        assertEquals(Status.CONFLICT, logger.record(ticket, VERIFIED))
        assertEquals(4, memory.rows.size)
    }

    @Test fun stopAndIdentity() {
        append(INTERRUPTED)
        assertEquals(Status.STOPPED, logger.record(ticket, OBSERVED))
        assertNull(logger.begin(Scope.OPERATION, Action.FILL))
        val next = logger.begin(Scope.GENERATION, Action.SAVE)!!
        val foreign = AuditLogger(Memory()) { 1L }.begin(Scope.JOB, Action.FILL)!!
        for (old in listOf(ticket, foreign, Ticket())) {
            assertEquals(Status.STALE, logger.record(old, CANCELLED))
        }
        assertEquals(Status.RECORDED, logger.record(next, CANCELLED))
        assertEquals(listOf(1,2), memory.rows.map { it.generation })
        assertEquals(listOf(0,0), memory.rows.map { it.observation })
    }

    @Test fun overflowPreservesUnknownAndStop() {
        append(OBSERVED, ALLOWED, SENT, UNKNOWN, INTERRUPTED)
        repeat(251) {
            val t = logger.begin(Scope.JOB, Action.SUBMIT)!!
            assertEquals(Status.RECORDED, logger.record(t, CANCELLED))
        }
        val overflow = logger.begin(Scope.JOB, Action.SUBMIT)!!
        repeat(344) { assertEquals(Status.FULL, logger.record(overflow, CANCELLED)) }
        assertNull(logger.begin(Scope.JOB, Action.SUBMIT))
        assertEquals(256, memory.rows.size)
        assertEquals(UNKNOWN, memory.rows[3].event)
        assertEquals(INTERRUPTED, memory.rows[4].event)
        assertEquals(CANCELLED, logger.gap()!!.missing)
        assertEquals(Status.FULL, logger.gap()!!.status)
    }

    @Test fun clockFaults() {
        append(OBSERVED)
        time = 0
        assertEquals(Status.CLOCK, logger.record(ticket, ALLOWED))
        for (source in listOf<() -> Long>({ -1L }, { error("synthetic") })) {
            val other = AuditLogger(Memory(), source)
            assertEquals(Status.CLOCK, other.record(other.begin(Scope.JOB, Action.FILL)!!, OBSERVED))
        }
        assertEquals(1, memory.rows.size)
    }

    @Test fun storageFailures() {
        for ((write, expected) in listOf(Write.FAILED to Status.FAILED,
            Write.UNKNOWN to Status.UNKNOWN, Write.CORRUPT to Status.CORRUPT)) {
            val store = Memory().also { it.write = write }
            val log = AuditLogger(store) { 0L }
            val t = log.begin(Scope.JOB, Action.SUBMIT)!!
            repeat(2) { assertEquals(expected, log.record(t, INTERRUPTED)) }
            assertEquals(if (write == Write.UNKNOWN) 1 else 0, store.rows.size)
            assertEquals(if (write == Write.FAILED) 0 else 1, store.isolates)
            assertNull(log.begin(Scope.JOB, Action.FILL))
        }
    }

    @Test fun doubleFault() {
        for (failure in listOf<() -> Boolean>({ false }, { error("synthetic") })) {
            val store = Memory()
            store.hook = { error("synthetic") }
            store.quarantineResult = failure
            val log = AuditLogger(store) { 0L }
            val t = log.begin(Scope.JOB, Action.FILL)!!
            repeat(2) { assertEquals(Status.EXCEPTION, log.record(t, CANCELLED)) }
            assertEquals(Isolation.UNCONFIRMED, log.gap()!!.isolation)
            assertEquals(1, store.isolates)
        }
    }

    @Test fun negativeDecisions() {
        append(OBSERVED, DENIED)
        assertEquals(Status.ORDER, logger.record(ticket, SENT))
        val t = logger.begin(Scope.OPERATION, Action.CLICK)!!
        for (e in listOf(OBSERVED, ALLOWED, SENT, REJECTED)) {
            assertEquals(Status.RECORDED, logger.record(t, e))
        }
        assertEquals(Status.ORDER, logger.record(t, VERIFIED))
        assertEquals(Status.ORDER, logger.record(t, UNKNOWN))
    }

    @Test fun missingPrefix() {
        append(OBSERVED)
        memory.rows.clear()
        assertEquals(Status.CORRUPT, logger.record(ticket, INTERRUPTED))
        assertEquals(Isolation.CONFIRMED, logger.gap()!!.isolation)
        assertTrue(memory.rows.isEmpty())
    }

    @Test fun races() {
        for ((first, second, expected) in listOf(
            Triple(OBSERVED, OBSERVED, Status.DUPLICATE),
            Triple(OBSERVED, CANCELLED, Status.RECORDED),
            Triple(CANCELLED, OBSERVED, Status.STOPPED)
        )) {
            val store = Memory()
            val log = AuditLogger(store) { 0L }
            val t = log.begin(Scope.JOB, Action.FILL)!!
            val inside = CountDownLatch(1)
            val started = CountDownLatch(1)
            store.hook = {
                assertEquals(Status.BUSY, log.record(t, second))
                inside.countDown()
                check(started.await(5, SECONDS))
            }
            val a = FutureTask { log.record(t, first) }
            val b = FutureTask { started.countDown(); log.record(t, second) }
            Thread(a).start()
            assertTrue(inside.await(5, SECONDS))
            Thread(b).start()
            assertEquals(Status.RECORDED, a.get(5, SECONDS))
            assertEquals(expected, b.get(5, SECONDS))
            assertEquals(if (expected == Status.RECORDED) 2 else 1, store.rows.size)
        }
    }
}
