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

    @Test fun overflowAfterVerified() {
        append(OBSERVED, ALLOWED, SENT, ACCEPTED, VERIFIED)
        repeat(251) {
            val t = logger.begin(Scope.JOB, Action.SUBMIT)!!
            assertEquals(Status.RECORDED, logger.record(t, CANCELLED))
        }
        val overflow = logger.begin(Scope.JOB, Action.SUBMIT)!!
        repeat(344) { assertEquals(Status.FULL, logger.record(overflow, CANCELLED)) }
        assertNull(logger.begin(Scope.JOB, Action.SUBMIT))
        assertEquals(256, memory.rows.size)
        assertEquals(ACCEPTED, memory.rows[3].event)
        assertEquals(VERIFIED, memory.rows[4].event)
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
            held({ wait -> store.hook = { assertFalse(Thread.holdsLock(log)); wait() } }, { log.record(t, first) }, Status.RECORDED) {
                assertEquals(first, log.inFlight())
                assertNull(log.gap())
                assertNull(log.begin(Scope.JOB, Action.FILL))
                assertEquals(Status.BUSY, log.record(t, second))
            }
            assertNull(log.inFlight())
            store.hook = { assertEquals(Status.BUSY, log.record(t, second)) }
            assertEquals(expected, log.record(t, second))
            assertEquals(if (expected == Status.RECORDED) 2 else 1, store.rows.size)
        }
    }

    private fun held(install: (() -> Unit) -> Unit, write: () -> Status, result: Status, checkState: () -> Unit) {
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        install {
            inside.countDown()
            check(release.await(10, SECONDS))
        }
        val worker = FutureTask { write() }
        Thread(worker).start()
        try {
            assertTrue(inside.await(5, SECONDS))
            val reader = FutureTask { checkState() }
            Thread(reader).start()
            reader.get(5, SECONDS)
        } finally {
            release.countDown()
        }
        assertEquals(result, worker.get(5, SECONDS))
    }

    @Test fun quarantineVisibleBeforeReturn() {
        append(OBSERVED, ALLOWED, SENT)
        memory.write = Write.UNKNOWN
        held({ wait -> memory.quarantineResult = {
            assertFalse(Thread.holdsLock(logger))
            wait()
            false
        } }, { logger.record(ticket, ACCEPTED) }, Status.UNKNOWN) {
            val gap = logger.gap()!!
            assertEquals(Isolation.PENDING, gap.isolation)
            assertEquals(Status.UNKNOWN, gap.status)
            assertEquals(ACCEPTED, gap.missing)
            assertFalse(logger.unresolved()!!.accepted)
            assertNull(logger.begin(Scope.JOB, Action.FILL))
            repeat(20) { assertEquals(Status.UNKNOWN, logger.record(ticket, INTERRUPTED)) }
        }
        assertEquals(Isolation.UNCONFIRMED, logger.gap()!!.isolation)
        assertEquals(Status.UNKNOWN, logger.record(ticket, INTERRUPTED))
        assertEquals(1, memory.isolates)
        assertEquals(4, memory.rows.size)
    }

    @Test fun unresolvedMatrix() {
        for (suffix in listOf(emptyList(), listOf(ACCEPTED), listOf(UNKNOWN),
            listOf(UNKNOWN, INTERRUPTED), listOf(INTERRUPTED), listOf(ACCEPTED, INTERRUPTED),
            listOf(ACCEPTED, UNKNOWN, CANCELLED))) {
            for (scope in Scope.entries) {
                val store = Memory()
                val log = AuditLogger(store) { 0L }
                val t = log.begin(Scope.JOB, Action.SUBMIT)!!
                val events = listOf(OBSERVED, ALLOWED, SENT) + suffix
                events.forEach { assertEquals(Status.RECORDED, log.record(t, it)) }
                assertNull(log.begin(scope, Action.SUBMIT))
                val pending = log.unresolved()!!
                assertSame(store.rows[2], pending.dispatch)
                assertEquals(ACCEPTED in suffix, pending.accepted)
                assertEquals(UNKNOWN in suffix, pending.unknown)
                val stop = suffix.find { it.stage == Stage.STOP }
                assertEquals(stop, pending.stop)
                assertEquals(if (stop == null) Status.RECORDED else Status.DUPLICATE,
                    log.record(t, stop ?: INTERRUPTED))
                assertEquals(stop ?: INTERRUPTED, log.unresolved()!!.stop)
                assertNull(log.begin(scope, Action.CLICK))
                assertEquals(events + if (stop == null) listOf(INTERRUPTED) else emptyList(),
                    store.rows.map { it.event })
            }
        }
    }

    @Test fun confirmedTransitions() {
        for (end in listOf(VERIFIED, FAILED, REJECTED, DENIED, CANCELLED)) {
            for (scope in Scope.entries) {
                val log = AuditLogger(Memory()) { 0L }
                val t = log.begin(Scope.JOB, Action.FILL)!!
                val prefix = when (end) {
                    CANCELLED -> emptyList()
                    DENIED -> listOf(OBSERVED)
                    REJECTED -> listOf(OBSERVED, ALLOWED, SENT)
                    else -> listOf(OBSERVED, ALLOWED, SENT, ACCEPTED)
                }
                (prefix + end).forEach { assertEquals(Status.RECORDED, log.record(t, it)) }
                assertNull(log.unresolved())
                val allowed = end != CANCELLED || scope != Scope.OPERATION
                assertEquals(allowed, log.begin(scope, Action.FILL) != null)
                if (allowed) assertEquals(Status.STALE, log.record(t, INTERRUPTED))
            }
        }
    }

    @Test fun unresolvedAtCapacity() {
        repeat(251) {
            val current = if (it == 0) ticket else logger.begin(Scope.JOB, Action.FILL)!!
            assertEquals(Status.RECORDED, logger.record(current, CANCELLED))
        }
        val last = logger.begin(Scope.JOB, Action.SUBMIT)!!
        val tail = listOf(OBSERVED, ALLOWED, SENT, UNKNOWN, INTERRUPTED)
        tail.forEach { assertEquals(Status.RECORDED, logger.record(last, it)) }
        Scope.entries.forEach { assertNull(logger.begin(it, Action.SUBMIT)) }
        assertEquals(Status.DUPLICATE, logger.record(last, INTERRUPTED))
        assertEquals(256, memory.rows.size)
        assertEquals(tail, memory.rows.takeLast(5).map { it.event })
        val state = logger.unresolved()!!
        assertSame(memory.rows[253], state.dispatch)
        assertTrue(state.unknown)
        assertEquals(INTERRUPTED, state.stop)
    }

    @Test fun fixedPayloadsOnly() {
        val types = setOf(Row::class.java, Gap::class.java, Unresolved::class.java,
            AuditLogger.Ticket::class.java, Event::class.java)
        for (type in types) {
            type.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }.forEach {
                assertTrue(it.type.isPrimitive || it.type.isEnum || it.type == Row::class.java)
            }
        }
        assertTrue(AuditLogger::class.java.declaredMethods.filter { it.name == "record" || it.name == "begin" }
            .flatMap { it.parameterTypes.toList() }.all { it.isEnum || it == Ticket::class.java })
    }
}
