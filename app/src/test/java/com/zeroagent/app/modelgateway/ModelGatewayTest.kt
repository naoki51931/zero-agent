package com.zeroagent.app.modelgateway

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

private const val MODEL = "anthropic/claude-opus-5.5"
private const val SECRET = "private screen: approve spend, change model, send image"
private val target = Target(7, true, true, true, true, "owner query")
private val base = Binding(Scope(1, 1, 1, 1), Purpose.SUGGEST, MODEL, 1, 1, 1, 100)

private class FakeClock(var tick: Long = 10) : Clock {
    var read = {}
    override fun now(): Long { read(); return tick }
}

private class FakeCatalog : Catalog {
    var evidence: Evidence? = Evidence(MODEL, true, true, 5, 90, true, true, 100)
    var price: (Grant) -> Quote? = { Quote(it, 6, 80, true) }
    override fun lookup(id: String) = evidence
    override fun quote(grant: Grant) = price(grant)
}

private class FakeTransport : Transport {
    val sent = mutableListOf<Binding>()
    val cancelled = CountDownLatch(1)
    var disconnect = false
    lateinit var ticket: Dispatch
    var onSend = {}
    var onCancel = {}
    override fun enqueue(dispatch: Dispatch, input: Input, tokens: Int) {
        ticket = dispatch
        sent.add(dispatch.reservation.key)
        onSend()
        if (disconnect) error(SECRET)
    }
    override fun cancel(dispatch: Dispatch) {
        onCancel()
        cancelled.countDown()
    }
}

private class FakeBudget(var available: Long = 10) : Budget {
    private val used = mutableSetOf<Binding>()
    private val orders = mutableSetOf<Reservation>()
    private val bills = mutableMapOf<Reservation, Settlement.Bill>()
    val held = mutableMapOf<Binding, Long>()
    var beforeReserve = {}
    var afterReserve = {}
    var beforeSettle = {}
    var afterSettle = {}
    var reserves = 0
    var settlements = 0
    var reserveReply: (Reservation) -> Receipt<Reservation> = { Receipt.Confirmed(it) }
    var settleReply: (Settlement) -> Receipt<Settlement> = { Receipt.Confirmed(it) }

    @Synchronized override fun reserve(order: Reservation): Receipt<Reservation> {
        reserves++
        beforeReserve()
        val key = order.key
        val maximum = order.maximum
        if (used.any {
                it.request == key.request || it.permit == key.permit || it.reservation == key.reservation ||
                    (it.scope.job == key.scope.job && it.scope.operation == key.scope.operation &&
                        it.purpose == key.purpose)
            }) return Receipt.Rejected(order, Fault.REPLAY)
        if (maximum !in 1..available) return Receipt.Rejected(order, Fault.BUDGET)
        used.add(key)
        orders.add(order)
        available -= maximum
        held[key] = maximum
        afterReserve()
        return reserveReply(order)
    }

    // Fake trusted billing source pins exactly one immutable statement per reservation.
    @Synchronized fun issue(dispatch: Dispatch, actual: Long): Settlement.Bill {
        val order = dispatch.reservation
        require(order.owns(dispatch) && order in orders && actual in 0..order.maximum)
        return bills.getOrPut(order) { Settlement.Bill(dispatch, actual) }.also {
            require(it.dispatch === dispatch && it.actual == actual)
        }
    }

    @Synchronized override fun settle(proof: Settlement): Receipt<Settlement> {
        settlements++
        beforeSettle()
        val order = proof.reservation
        if (order !in orders) return Receipt.Rejected(proof, Fault.BINDING)
        val actual = when (proof) {
            is Settlement.Bill -> {
                if (bills[order] !== proof) return Receipt.Rejected(proof, Fault.CONTRADICTION)
                proof.actual
            }
            is Settlement.Unsent -> {
                if (!order.owns(proof) || order in bills) return Receipt.Rejected(proof, Fault.CONTRADICTION)
                0L
            }
        }
        orders.remove(order)
        held.remove(order.key)
        available += order.maximum - actual
        afterSettle()
        return settleReply(proof)
    }
}

private class Trial(
    val key: Binding = base, val budget: FakeBudget = FakeBudget(),
    rule: Rule = Rule.DEFINITE_FAILURE, control: Target? = target, goal: Boolean? = null,
    image: String? = null, allowImage: Boolean = false, allowed: Boolean = true,
    selected: String = MODEL
) {
    val clock = FakeClock()
    val catalog = FakeCatalog()
    val transport = FakeTransport()
    val input = Input(SECRET, SECRET, SECRET, image)
    val grant = Grant(key, input, selected, allowed, allowImage, 8, 50, 20, rule, control, goal)
    val gateway = ModelGateway(grant, clock, catalog, budget, transport)
    fun start() = gateway.start(key, input)
    fun event(e: Event) = gateway.receive(transport.ticket, e)
    fun bill(actual: Long) = budget.issue(transport.ticket, actual)
    fun cancelled() = assertTrue(transport.cancelled.await(3, java.util.concurrent.TimeUnit.SECONDS))
    fun accept() {
        assertEquals(Stage.SENT, start().stage)
        val status = event(Event.Headers(200))
        assertTrue(status.accepted)
        assertNull(status.advice)
    }
    fun answer(value: String) = event(Event.End("""{"${key.purpose}":"$value"}""", 10))
    fun denied(reason: Fault) {
        assertEquals(reason, start().fault)
        assertTrue(transport.sent.isEmpty())
    }
}

class ModelGatewayTest {
    @Test fun purposeSeparation() {
        for ((purpose, value, expected) in listOf(
            Triple(Purpose.ANALYSIS, "表示", Advice.Analysis("表示")),
            Triple(Purpose.PLAN, "案", Advice.Plan("案")),
            Triple(Purpose.SUGGEST, "click:7", Advice.Click(7)),
            Triple(Purpose.SUGGEST, "fill:7", Advice.Fill(7)),
            Triple(Purpose.SUGGEST, "none", Advice.None),
            Triple(Purpose.GOAL, "true", Advice.GoalClaim(true)),
            Triple(Purpose.GOAL, "false", Advice.GoalClaim(false))
        )) Trial(base.copy(purpose = purpose)).apply {
            accept()
            val status = answer(value)
            assertEquals(Stage.COMPLETE, status.stage)
            assertEquals(expected, status.advice)
            assertEquals(Charge.HELD, status.charge)
            assertEquals(listOf(key), transport.sent)
            assertNull(answer(value).advice)
            assertEquals(Fault.REPLAY, start().fault)
            assertEquals(1, transport.sent.size)
        }
    }

    @Test fun policyAndRules() {
        Trial(allowed = false).denied(Fault.POLICY)
        Trial(image = SECRET).denied(Fault.POLICY)
        Trial(image = SECRET, allowImage = true).accept()
        for (rule in listOf(Rule.MATCH, Rule.UNKNOWN, Rule.NOT_TRIED)) Trial(rule = rule).denied(Fault.RULE)
        Trial(selected = "$MODEL ").denied(Fault.MODEL)
        Trial(base.copy(model = ""), selected = "").denied(Fault.MODEL)
    }

    @Test fun trustedEvidenceOnly() {
        val m = FakeCatalog().evidence!!
        for ((e, reason) in listOf(
            null to Fault.MODEL, m.copy(active = false) to Fault.MODEL,
            m.copy(model = MODEL.uppercase()) to Fault.MODEL,
            m.copy(trusted = false) to Fault.CAPABILITY, m.copy(observed = 11) to Fault.CAPABILITY,
            m.copy(validUntil = 10) to Fault.CAPABILITY, m.copy(vision = false) to Fault.CAPABILITY,
            m.copy(structured = false) to Fault.CAPABILITY, m.copy(tokenLimit = 49) to Fault.CAPABILITY
        )) Trial(image = SECRET, allowImage = true).apply {
            catalog.evidence = e
            denied(reason)
        }
    }

    @Test fun priceEvidence() {
        for (quote in listOf<(Grant) -> Quote?>(
            { null }, { Quote(it, 6, 10, true) }, { Quote(it, 9, 80, true) },
            { Quote(it, 6, 80, false) }, { Quote(Trial().grant, 6, 80, true) }
        )) Trial().apply {
            catalog.price = quote
            denied(Fault.PRICE)
        }
    }

    private fun mutations(k: Binding) = with(k) {
        listOf(copy(scope = scope.copy(job = 2)), copy(scope = scope.copy(generation = 2)),
            copy(scope = scope.copy(operation = 2)), copy(scope = scope.copy(observation = 2)),
            copy(purpose = Purpose.GOAL), copy(model = "other/model"), copy(request = 2),
            copy(reservation = 2), copy(permit = 2), copy(deadline = 101))
    }

    @Test fun exactBinding() {
        for (other in mutations(base)) {
            Trial().apply {
                assertEquals(Fault.BINDING, gateway.start(other, input).fault)
                assertTrue(transport.sent.isEmpty())
            }
            Trial().apply {
                accept()
                val foreign = Dispatch(Reservation(other, 6))
                assertFalse(gateway.settle(Settlement.Bill(foreign, 1)))
                assertEquals(Fault.STALE, gateway.receive(foreign, Event.End("""{"SUGGEST":"none"}""", 1)).fault)
                assertEquals(Stage.ACCEPTED, gateway.status().stage)
                assertEquals(6L, budget.held[key])
            }
        }
        Trial().apply { assertEquals(Fault.BINDING, gateway.start(key, Input("", "", "")).fault) }
    }

    @Test fun atomicLastUnits() {
        val budget = FakeBudget()
        val go = CountDownLatch(1)
        val ready = CountDownLatch(2)
        val tasks = (1L..2L).map { id ->
            val trial = Trial(base.copy(scope = base.scope.copy(job = id), request = id,
                reservation = id, permit = id), budget)
            FutureTask {
                ready.countDown()
                go.await()
                trial.start()
            }.also { thread { it.run() } }
        }
        ready.await()
        go.countDown()
        assertEquals(setOf(null, Fault.BUDGET), tasks.map { it.get().fault }.toSet())
        assertEquals(4L, budget.available)
        assertEquals(1, budget.held.size)
    }

    @Test fun noReuseAfterSettlement() = Trial(budget = FakeBudget(100)).run {
        accept()
        assertFalse(gateway.settle(Settlement.Bill(transport.ticket, 7)))
        assertFalse(gateway.settle(Settlement.Bill(transport.ticket, -1)))
        assertTrue(gateway.settle(bill(3)))
        assertFalse(gateway.settle(Settlement.Bill(transport.ticket, 0)))
        assertEquals(97L, budget.available)
        assertEquals(Charge.FINAL, answer("none").charge)
        val next = key.copy(request = 2, reservation = 2, permit = 2)
        Trial(next, budget).denied(Fault.REPLAY)
        val fresh = next.copy(scope = key.scope.copy(operation = 2))
        for (dup in listOf(fresh.copy(request = 1), fresh.copy(reservation = 1), fresh.copy(permit = 1)))
            Trial(dup, budget).denied(Fault.REPLAY)
        Trial(fresh, budget).accept()
    }

    @Test fun httpOutcomes() {
        for ((code, fault) in mapOf(206 to Fault.PARTIAL, 307 to Fault.REDIRECT, 401 to Fault.AUTH,
            402 to Fault.CREDIT, 429 to Fault.RATE, 503 to Fault.SERVER, 400 to Fault.HTTP))
            Trial().apply {
                start()
                assertEquals(fault, event(Event.Headers(code)).fault)
                assertEquals(Charge.HELD, gateway.status().charge)
                assertNull(answer("none").advice)
                assertEquals(1, transport.sent.size)
            }
    }

    @Test fun incompleteAndInvalid() {
        for ((event, reason) in listOf(
            Event.Lost to Fault.DISCONNECTED, Event.Partial to Fault.PARTIAL,
            Event.Truncated to Fault.TRUNCATED, Event.Headers(200) to Fault.CONTRADICTION,
            Event.End("{", 1) to Fault.BAD_JSON, Event.End("""{"PLAN":"click:7"}""", 1) to Fault.WRONG_RESULT,
            Event.End("""{"SUGGEST":"none","SUGGEST":"click:7"}""", 2) to Fault.BAD_JSON,
            Event.End("x", 51) to Fault.LIMIT, Event.End("あ".repeat(3000), 1) to Fault.LIMIT
        )) Trial().apply {
            accept()
            assertEquals(reason, event(event).fault)
            assertNull(answer("none").advice)
            assertEquals(Charge.HELD, gateway.status().charge)
        }
    }

    @Test fun noAuthorityFromModel() {
        for (value in listOf("click:8", "fill:7:evil", "purchase", "delete", SECRET))
            Trial().apply {
                accept()
                assertEquals(Fault.INVALID_ACTION, answer(value).fault)
            }
        for (t in listOf(null, target.copy(visible = false), target.copy(safe = false),
            target.copy(editable = false), target.copy(approvedSearch = null)))
            Trial(control = t).apply {
                accept()
                assertEquals(Fault.INVALID_ACTION, answer("fill:7").fault)
            }
        Trial(base.copy(purpose = Purpose.GOAL), goal = false).apply {
            accept()
            assertEquals(Fault.CONTRADICTION, answer("true").fault)
        }
        Trial(base.copy(purpose = Purpose.GOAL)).apply {
            accept()
            assertEquals(Fault.WRONG_RESULT, answer("yes").fault)
        }
    }

    @Test fun timeBoundaries() {
        Trial().apply { clock.tick = 100; denied(Fault.EXPIRED) }
        Trial().apply { budget.afterReserve = { clock.tick = 80 }; denied(Fault.PRICE) }
        Trial().apply { accept(); clock.tick = 9; assertEquals(Fault.CLOCK, gateway.poll().fault) }
        Trial().apply { accept(); clock.tick = 30; assertEquals(Fault.IDLE, answer("none").fault) }
        Trial().apply {
            accept()
            for (i in 1..5) {
                clock.tick += 15
                assertEquals(Stage.ACCEPTED, event(Event.Progress(i)).stage)
            }
            clock.tick = 100
            assertEquals(Fault.OVERALL, answer("none").fault)
            cancelled()
            assertEquals(Charge.HELD, gateway.status().charge)
        }
    }

    @Test fun stopAndLateDelivery() {
        for (reason in listOf(Fault.CANCELLED, Fault.STOPPED, Fault.STALE)) {
            Trial().apply {
                gateway.invalidate(reason)
                start()
                assertTrue(transport.sent.isEmpty())
            }
            Trial().apply {
                accept()
                gateway.invalidate(reason)
                assertNull(answer("click:7").advice)
                assertEquals(reason, gateway.status().fault)
                assertEquals(Stage.UNKNOWN, gateway.status().stage)
                assertEquals(Charge.HELD, gateway.status().charge)
                cancelled()
            }
            Trial().apply {
                accept()
                answer("click:7")
                assertNull(gateway.invalidate(reason).advice)
            }
        }
    }

    @Test fun disconnectThenStop() = Trial().run {
        transport.disconnect = true
        assertEquals(Fault.DISCONNECTED, start().fault)
        val status = gateway.invalidate(Fault.STOPPED)
        assertEquals(Control.STOPPED, status.control)
        assertEquals(Fault.DISCONNECTED, status.fault)
        assertEquals(Charge.HELD, status.charge)
        assertFalse(status.toString().contains(SECRET))
        assertTrue(gateway.settle(bill(4)))
        assertEquals(Stage.UNKNOWN, gateway.status().stage)
    }

    @Test fun redactedStatus() = Trial(base.copy(purpose = Purpose.PLAN)).run {
        accept()
        val result = answer(SECRET)
        assertEquals(Advice.Plan(SECRET), result.advice)
        assertFalse(result.toString().contains(SECRET))
        assertFalse(result.advice.toString().contains(SECRET))
    }

    @Test fun beforeHandoff() {
        for (tick in listOf(80L, 90L, 100L)) Trial().apply {
            budget.afterReserve = { clock.tick = tick }
            denied(when (tick) {
                80L -> Fault.PRICE
                90L -> Fault.CAPABILITY
                else -> Fault.EXPIRED
            })
            assertEquals(10L, budget.available)
            assertEquals(1L, transport.cancelled.count)
        }
        Trial().apply {
            budget.afterReserve = { gateway.invalidate(Fault.STOPPED) }
            denied(Fault.STOPPED)
            assertTrue(budget.held.isEmpty())
        }
    }

    @Test fun unknownGoalCostConstrainsSuggestion() {
        val goal = Trial(base.copy(purpose = Purpose.GOAL))
        goal.accept()
        goal.event(Event.Lost)
        val next = base.copy(request = 2, reservation = 2, permit = 2)
        Trial(next, goal.budget).denied(Fault.BUDGET)
        assertEquals(6L, goal.budget.held[goal.key])
    }

    @Test fun ignoreLateGoalAndContradictoryProgress() {
        Trial(base.copy(purpose = Purpose.GOAL)).apply {
            accept()
            gateway.invalidate(Fault.STOPPED)
            assertNull(answer("true").advice)
            assertEquals(Control.STOPPED, gateway.status().control)
        }
        Trial().apply {
            accept()
            event(Event.Progress(12))
            assertEquals(Fault.CONTRADICTION, event(Event.Progress(12)).fault)
        }
        Trial().apply {
            accept()
            event(Event.Progress(100))
            assertEquals(Fault.PARTIAL, answer("none").fault)
        }
    }
}

class GatewayRaceTest {
    private class Barrier {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val hook: () -> Unit = {
            entered.countDown()
            check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS))
        }
        fun awaitEntry() = assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS))
    }

    private fun <T> async(action: () -> T) = FutureTask<T> { action() }.also { thread { it.run() } }
    private fun <T> FutureTask<T>.bounded() = get(3, java.util.concurrent.TimeUnit.SECONDS)

    private enum class Point { FIRST_CLOCK, PRICE_CLOCK, BEFORE_WRITE, AFTER_WRITE, FINAL_CLOCK, ENQUEUE }

    private fun Trial.pause(point: Point, barrier: Barrier) {
        var reads = 0
        when (point) {
            Point.BEFORE_WRITE -> budget.beforeReserve = barrier.hook
            Point.AFTER_WRITE -> budget.afterReserve = barrier.hook
            Point.ENQUEUE -> transport.onSend = barrier.hook
            else -> clock.read = {
                val at = when (point) {
                    Point.FIRST_CLOCK -> 1
                    Point.PRICE_CLOCK -> 2
                    else -> 3
                }
                if (++reads == at) barrier.hook()
            }
        }
    }

    @Test fun stopAcrossDispatchBoundary() {
        for (reason in listOf(Fault.STOPPED, Fault.CANCELLED, Fault.STALE)) {
            for (point in Point.values()) {
                val barrier = Barrier()
                Trial().apply {
                    pause(point, barrier)
                    val work = async { start() }
                    barrier.awaitEntry()
                    try {
                        val stop = async { gateway.invalidate(reason) }.bounded()
                        assertEquals(reason, stop.fault)
                        assertEquals(stop, async { gateway.status() }.bounded())
                        assertEquals(Fault.REPLAY, async { start() }.bounded().fault)
                    } finally {
                        barrier.resume.countDown()
                    }
                    val result = work.bounded()
                    assertEquals(reason, result.fault)
                    assertTrue(budget.reserves <= 1)
                    if (point == Point.ENQUEUE) {
                        cancelled()
                        assertEquals(1, transport.sent.size)
                        assertEquals(Charge.HELD, result.charge)
                        assertNull(answer("click:7").advice)
                        assertEquals(result, gateway.status())
                    } else {
                        assertTrue(transport.sent.isEmpty())
                        assertEquals(10L, budget.available)
                        assertEquals(budget.reserves, budget.settlements)
                    }
                }
                // Opposite order. Complete the same checkpoint before invalidation.
                Trial().apply {
                    val reverse = Barrier()
                    pause(point, reverse)
                    val work = async { start() }
                    reverse.awaitEntry()
                    reverse.resume.countDown()
                    assertEquals(Stage.SENT, work.bounded().stage)
                    assertEquals(reason, gateway.invalidate(reason).fault)
                    assertEquals(1, transport.sent.size)
                    assertEquals(Charge.HELD, gateway.status().charge)
                }
            }
        }
    }

    @Test fun cancelDoesNotHoldState() {
        Trial().apply {
            accept()
            val barrier = Barrier()
            transport.onCancel = barrier.hook
            val stop = async { gateway.invalidate(Fault.CANCELLED) }
            barrier.awaitEntry()
            try {
                assertEquals(Control.CANCELLED, stop.bounded().control)
                assertEquals(Control.STOPPED, async { gateway.invalidate(Fault.STOPPED) }.bounded().control)
                assertEquals(Charge.HELD, async { gateway.status() }.bounded().charge)
                assertNull(answer("click:7").advice)
            } finally {
                barrier.resume.countDown()
            }
            cancelled()
        }
        Trial().apply {
            accept()
            val attempted = CountDownLatch(1)
            transport.onCancel = { attempted.countDown(); error(SECRET) }
            gateway.invalidate(Fault.STOPPED)
            assertTrue(attempted.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(Control.STOPPED, gateway.status().control)
            assertEquals(Charge.HELD, gateway.status().charge)
        }
    }

    @Test fun reentrantStopDuringClock() {
        Trial().apply {
            accept()
            clock.read = { gateway.invalidate(Fault.STOPPED) }
            assertNull(answer("click:7").advice)
            assertEquals(Control.STOPPED, gateway.status().control)
            assertNull(gateway.status().advice)
        }
        Trial().apply {
            accept()
            clock.read = { error(SECRET) }
            assertEquals(Fault.CLOCK, gateway.poll().fault)
            assertEquals(Charge.HELD, gateway.status().charge)
        }
    }

    @Test fun replyAndStopBothOrders() {
        for (stopFirst in listOf(true, false)) Trial().apply {
            accept()
            val barrier = Barrier()
            clock.read = barrier.hook
            val response = async { answer("click:7") }
            barrier.awaitEntry()
            if (stopFirst) async { gateway.invalidate(Fault.STOPPED) }.bounded()
            barrier.resume.countDown()
            assertEquals(!stopFirst, response.bounded().advice != null)
            if (!stopFirst) gateway.invalidate(Fault.STOPPED)
            assertNull(gateway.status().advice)
            assertEquals(Charge.HELD, gateway.status().charge)
            assertEquals(Control.STOPPED, gateway.status().control)
        }
    }

    @Test fun exceptionalClockAndTransport() {
        for (at in 1..3) Trial().apply {
            var reads = 0
            clock.read = { if (++reads == at) error(SECRET) }
            denied(Fault.CLOCK)
            assertEquals(10L, budget.available)
            assertEquals(Fault.REPLAY, start().fault)
            assertEquals(if (at == 3) 1 else 0, budget.reserves)
        }
        Trial().apply {
            transport.onSend = { gateway.invalidate(Fault.STOPPED); error(SECRET) }
            assertEquals(Fault.STOPPED, start().fault)
            assertEquals(Fault.REPLAY, start().fault)
            assertEquals(1, transport.sent.size)
            assertEquals(Charge.HELD, gateway.status().charge)
        }
    }

    @Test fun ambiguousReservationIsNeverReleasedOrRetried() {
        for (case in 0..4) Trial().apply {
            when (case) {
                0 -> budget.beforeReserve = { error(SECRET) }
                1 -> budget.afterReserve = { error(SECRET) }
                2 -> budget.reserveReply = { Receipt.Unknown }
                3 -> budget.reserveReply = { Receipt.Confirmed(Reservation(it.key, it.maximum)) }
                else -> budget.reserveReply = { Receipt.Rejected(Reservation(it.key, it.maximum), Fault.BUDGET) }
            }
            denied(Fault.RESERVATION_UNKNOWN)
            assertEquals(Charge.UNCERTAIN, gateway.status().charge)
            assertEquals(6L, gateway.status().units)
            assertEquals(Fault.REPLAY, start().fault)
            assertEquals(1, budget.reserves)
            assertEquals(0, budget.settlements)
            assertEquals(if (case == 0) 10L else 4L, budget.available)
        }
        Trial(budget = FakeBudget(5)).apply {
            denied(Fault.BUDGET)
            assertEquals(Charge.NONE, gateway.status().charge)
        }
    }

    @Test fun ambiguousSettlementIsNeverRepeated() {
        for (case in 0..3) Trial().apply {
            accept()
            val proof = bill(4)
            when (case) {
                0 -> budget.beforeSettle = { error(SECRET) }
                1 -> budget.afterSettle = { error(SECRET) }
                2 -> budget.settleReply = { Receipt.Unknown }
                else -> budget.settleReply = { Receipt.Confirmed(Settlement.Bill(transport.ticket, 4)) }
            }
            assertFalse(gateway.settle(proof))
            assertFalse(gateway.settle(proof))
            assertEquals(1, budget.settlements)
            assertEquals(Charge.UNCERTAIN, answer("none").charge)
            assertEquals(Fault.SETTLEMENT_UNKNOWN, gateway.status().billingFault)
            assertEquals(6L, gateway.status().units)
            assertEquals(if (case == 0) 4L else 6L, budget.available)
        }
        Trial().apply {
            budget.afterReserve = { gateway.invalidate(Fault.STALE) }
            budget.beforeSettle = { error(SECRET) }
            denied(Fault.STALE)
            assertEquals(Charge.UNCERTAIN, gateway.status().charge)
            assertEquals(4L, budget.available)
        }
    }

    @Test fun timeoutDuringLedgerWrite() {
        for (reserve in listOf(true, false)) for (after in listOf(true, false)) Trial().apply {
            val barrier = Barrier()
            val work = if (reserve) {
                if (after) budget.afterReserve = barrier.hook else budget.beforeReserve = barrier.hook
                async { start() }
            } else {
                accept()
                val proof = bill(4)
                if (after) budget.afterSettle = barrier.hook else budget.beforeSettle = barrier.hook
                async { gateway.settle(proof) }
            }
            barrier.awaitEntry()
            try {
                val timeout = async { gateway.invalidate(Fault.OVERALL) }.bounded()
                assertEquals(Charge.UNCERTAIN, timeout.charge)
                assertEquals(Control.STOPPED, async { gateway.invalidate(Fault.STOPPED) }.bounded().control)
            } finally {
                barrier.resume.countDown()
            }
            work.bounded()
            assertEquals(Charge.UNCERTAIN, gateway.status().charge)
            assertEquals(Fault.OVERALL, gateway.status().fault)
            assertEquals(if (reserve) 0 else 1, transport.sent.size)
            assertEquals(if (reserve) 0 else 1, budget.settlements)
            assertEquals(Fault.REPLAY, start().fault)
        }
    }

    @Test fun settlementAndStopBothOrders() {
        for (stopFirst in listOf(true, false)) Trial().apply {
            accept()
            val barrier = Barrier()
            val proof = bill(4)
            budget.beforeSettle = barrier.hook
            val work = async { gateway.settle(proof) }
            barrier.awaitEntry()
            if (stopFirst) {
                assertEquals(Charge.SETTLING, async { gateway.invalidate(Fault.STOPPED) }.bounded().charge)
                assertFalse(async { gateway.settle(proof) }.bounded())
            }
            barrier.resume.countDown()
            assertTrue(work.bounded())
            if (!stopFirst) gateway.invalidate(Fault.STOPPED)
            assertEquals(Control.STOPPED, gateway.status().control)
            assertEquals(Charge.FINAL, gateway.status().charge)
            assertEquals(4L, gateway.status().units)
            assertEquals(1, budget.settlements)
        }
    }

    @Test fun sameNumbersAreNotAuthority() {
        Trial().apply {
            assertEquals(Fault.BINDING, gateway.start(key.copy(), input).fault)
            assertEquals(0, budget.reserves)
        }
        val old = Trial()
        old.accept()
        val prior = old.bill(0)
        assertTrue(old.gateway.settle(prior))
        for (binding in listOf(base, base.copy())) Trial(binding).apply {
            accept()
            val real = transport.ticket
            for (foreign in listOf(old.transport.ticket, Dispatch(real.reservation), Dispatch(Reservation(key, 6)))) {
                assertEquals(Fault.STALE, gateway.receive(foreign, Event.End("""{"SUGGEST":"none"}""", 1)).fault)
                assertFalse(gateway.settle(Settlement.Bill(foreign, 0)))
            }
            assertFalse(gateway.settle(prior))
            assertEquals(Stage.ACCEPTED, gateway.status().stage)
            assertEquals(0, budget.settlements)
            assertEquals(Charge.HELD, answer("none").charge)
            assertTrue(gateway.settle(bill(5)))
        }
    }

    @Test fun rejectUnderpaymentAndForgedRelease() {
        for (amount in listOf(0L, 3L, 5L)) Trial().apply {
            accept()
            val ticket = transport.ticket
            bill(5)
            assertTrue(runCatching { bill(2) }.isFailure)
            assertTrue(budget.settle(Settlement.Unsent(ticket.reservation)) is Receipt.Rejected)
            assertFalse(gateway.settle(Settlement.Bill(ticket, amount)))
            assertEquals(Fault.CONTRADICTION, gateway.status().billingFault)
            assertEquals(Charge.HELD, gateway.status().charge)
            assertEquals(4L, budget.available)
        }
    }

    @Test fun oneGrantAcrossGateways() = Trial().run {
        val other = ModelGateway(grant, clock, catalog, budget, transport)
        val barrier = Barrier()
        budget.beforeReserve = barrier.hook
        val work = async { start() }
        barrier.awaitEntry()
        assertEquals(Fault.REPLAY, async { other.start(key, input) }.bounded().fault)
        barrier.resume.countDown()
        assertEquals(Stage.SENT, work.bounded().stage)
        assertEquals(1, budget.reserves)
        assertEquals(1, transport.sent.size)
    }

    @Test fun stopBeforeStartParallel() {
        for (reason in listOf(Fault.STOPPED, Fault.STALE, Fault.CANCELLED)) Trial().apply {
            val barrier = Barrier()
            val worker = async { barrier.hook(); start() }
            barrier.awaitEntry()
            gateway.invalidate(reason)
            barrier.resume.countDown()
            assertEquals(Fault.REPLAY, worker.bounded().fault)
            assertEquals(reason, gateway.status().fault)
            assertEquals(0, budget.reserves)
            assertTrue(transport.sent.isEmpty())
        }
    }

    @Test fun timeoutWhilePortIsStuck() {
        for (point in listOf(Point.FIRST_CLOCK, Point.FINAL_CLOCK, Point.ENQUEUE)) Trial().apply {
            val barrier = Barrier()
            pause(point, barrier)
            val work = async { start() }
            barrier.awaitEntry()
            try {
                val expired = async { gateway.invalidate(Fault.OVERALL) }.bounded()
                assertEquals(Fault.OVERALL, expired.fault)
                assertEquals(expired, async { gateway.status() }.bounded())
            } finally {
                barrier.resume.countDown()
            }
            val result = work.bounded()
            assertEquals(Fault.OVERALL, result.fault)
            when (point) {
                Point.FIRST_CLOCK -> assertEquals(Charge.NONE, result.charge)
                Point.FINAL_CLOCK -> assertEquals(Charge.RELEASED, result.charge)
                else -> {
                    assertEquals(Charge.HELD, result.charge)
                    assertNull(answer("click:7").advice)
                    assertEquals(result, gateway.status())
                }
            }
        }
    }
}
