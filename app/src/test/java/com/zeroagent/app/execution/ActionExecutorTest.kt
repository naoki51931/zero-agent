package com.zeroagent.app.execution

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ActionExecutorTest {
    private val o = Observation(Handle(), 1, 10, 20, Handle(), Handle(), Handle())
    private val fill = Action(1, 2, 3, o, Kind.FILL, Expected.TEXT_MATCH, Risk.LOCAL, Sample.ALPHA)
    private val field = FakeTarget(o.window, o.screen, o.node, Kind.FILL, Risk.LOCAL,
        Surface.FRONT, 1, visible = true, enabled = true, focused = true)

    private class Fixture(val action: Action, target: FakeTarget, fail: Boolean = false) {
        val port = FakePort(fail)
        val owner = ExecutionOwner(action, target, 10, port)
        val ticket = checkNotNull(owner.authorize(action.risk))
        fun reserve() = checkNotNull(owner.executor.reserve(action, ticket))
        fun noRetry(key: Reservation) {
            assertNull(owner.authorize(action.risk))
            assertNull(owner.executor.reserve(action, ticket))
            owner.executor.dispatch(key)
        }
    }

    @Test fun normalOperationsAndReplies() {
        for (kind in Kind.entries) for (reply in Reply.entries) {
            val a = fill.copy(kind = kind, expected = kind.expected,
                value = if (kind == Kind.FILL) Sample.ALPHA else null)
            val f = Fixture(a, field.copy(capability = kind, focused = kind == Kind.FILL))
            val key = f.reserve()
            assertEquals(State.PENDING, f.owner.executor.dispatch(key).state)
            assertSame(a, f.port.sent)
            val result = f.owner.respond(key, reply)
            assertEquals(State.valueOf(reply.name), result.state)
            assertEquals(result, f.owner.respond(key, Reply.UNKNOWN))
            f.noRetry(key)
            assertEquals(1, f.port.calls)
        }
    }

    @Test fun unsafeOrIndistinguishableTargets() {
        val invalid = listOf(field.copy(window = Handle()), field.copy(screen = Handle()),
            field.copy(node = Handle()), field.copy(focused = false), field.copy(enabled = false),
            field.copy(visible = false), field.copy(matches = 0), field.copy(matches = 2),
            field.copy(capability = Kind.CLICK), field.copy(risk = Risk.PAID)) +
            Surface.entries.filter { it != Surface.FRONT }.map { field.copy(surface = it) }
        for (target in invalid) {
            assertNull(ExecutionOwner(fill, target, 10, FakePort()).authorize())
            val f = Fixture(fill, field)
            val key = f.reserve()
            f.owner.changed(target)
            f.owner.changed(field)
            assertEquals(State.NOT_SENT, f.owner.executor.dispatch(key).state)
            assertEquals(0, f.port.calls)
        }
    }

    @Test fun exactBindingAndOwnerIdentity() {
        val f = Fixture(fill, field)
        val other = Fixture(fill, field)
        val variants = listOf(fill.copy(job = 2), fill.copy(generation = 3), fill.copy(operation = 4),
            fill.copy(kind = Kind.CLICK), fill.copy(expected = Expected.SCREEN_CHANGE),
            fill.copy(risk = Risk.EXTERNAL), fill.copy(value = Sample.BETA), fill.copy(value = null)) +
            listOf(o.copy(id = 2), o.copy(source = Handle()), o.copy(at = 9), o.copy(expires = 21),
                o.copy(window = Handle()), o.copy(screen = Handle()), o.copy(node = Handle()))
                .map { fill.copy(observation = it) }
        for (a in variants) assertNull(f.owner.executor.reserve(a, f.ticket))
        assertNull(f.owner.executor.reserve(fill, other.ticket))
        val key = f.reserve()
        val stale = other.reserve()
        assertEquals(State.RESERVED, f.owner.executor.dispatch(stale).state)
        assertEquals(0, f.port.calls)
        f.owner.executor.dispatch(key)
        assertEquals(State.PENDING, f.owner.respond(stale, Reply.ACCEPTED).state)
        f.noRetry(key)
        assertEquals(1, f.port.calls)
    }

    @Test fun rejectInvalidIntentAndTime() {
        for (a in listOf(fill.copy(value = null), fill.copy(expected = Expected.VIEWPORT_CHANGE),
            fill.copy(operation = 0), fill.copy(observation = o.copy(at = 11)),
            fill.copy(observation = o.copy(expires = 10)), fill.copy(risk = Risk.UNKNOWN))) {
            assertNull(ExecutionOwner(a, field.copy(risk = a.risk), 10, FakePort()).authorize(a.risk))
        }
    }

    @Test fun interruptionsAcrossBoundaries() {
        val events = mapOf<Interrupt, (ExecutionOwner) -> Receipt>(
            Interrupt.STOP to { it.stop() }, Interrupt.CANCEL to { it.cancel() },
            Interrupt.TIMEOUT to { it.advance(20) }, Interrupt.CHANGE to { it.changed(field) })
        for ((reason, event) in events) for (phase in 0..2) {
            val f = Fixture(fill, field)
            val key = if (phase == 0) Reservation() else f.reserve()
            if (phase == 2) f.owner.executor.dispatch(key)
            val receipt = event(f.owner)
            assertEquals(reason, receipt.interruption)
            assertEquals(if (phase == 2) State.UNKNOWN else State.NOT_SENT, receipt.state)
            assertEquals(receipt, f.owner.respond(key, Reply.ACCEPTED))
            f.noRetry(key)
            assertEquals(if (phase == 2) 1 else 0, f.port.calls)
        }
    }

    @Test fun explicitHighRiskOnlyAndNoReplay() {
        for (risk in listOf(Risk.PAID, Risk.EXTERNAL)) for (fail in listOf(true, false)) {
            val a = fill.copy(kind = Kind.CLICK, expected = Expected.SCREEN_CHANGE, risk = risk, value = null)
            val target = field.copy(capability = Kind.CLICK, risk = risk)
            val owner = ExecutionOwner(a, target, 10, FakePort())
            assertNull(owner.authorize())
            assertNull(owner.authorize(Risk.LOCAL))
            val f = Fixture(a, target, fail)
            val key = f.reserve()
            f.owner.executor.dispatch(key)
            val result = f.owner.advance(20)
            assertEquals(State.UNKNOWN, result.state)
            assertEquals(if (fail) Interrupt.PORT_FAILURE else Interrupt.TIMEOUT, result.interruption)
            assertEquals(result, f.owner.respond(key, Reply.NOT_SENT))
            f.noRetry(key)
            assertEquals(1, f.port.calls)
        }
    }

    @Test fun concurrentReservationAndDispatch() {
        val pool = Executors.newFixedThreadPool(20)
        try {
            repeat(20) {
                val f = Fixture(fill, field)
                val barrier = CyclicBarrier(20)
                val requests = List(20) {
                    pool.submit<Boolean> {
                        barrier.await(10, TimeUnit.SECONDS)
                        val key = f.owner.executor.reserve(fill, f.ticket)
                        if (key != null) f.owner.executor.dispatch(key)
                        key != null
                    }
                }
                assertEquals(1, requests.count { it.get(15, TimeUnit.SECONDS) })
                assertEquals(1, f.port.calls)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
