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
    override fun now() = tick
}

private class FakeCatalog : Catalog {
    var evidence: Evidence? = Evidence(MODEL, true, true, 5, 90, true, true, 100)
    var price: (Grant) -> Quote? = { Quote(it, 6, 80, true) }
    override fun lookup(id: String) = evidence
    override fun quote(grant: Grant) = price(grant)
}

private class FakeTransport : Transport {
    val sent = mutableListOf<Binding>()
    var cancelled = 0
    var disconnect = false
    override fun enqueue(key: Binding, input: Input, tokens: Int) {
        sent.add(key)
        if (disconnect) error(SECRET)
    }
    override fun cancel(key: Binding) { cancelled++ }
}

private class FakeBudget(var available: Long = 10) : Budget {
    private val used = mutableSetOf<Binding>()
    val held = mutableMapOf<Binding, Long>()
    var afterReserve = {}
    @Synchronized override fun reserve(key: Binding, maximum: Long): Fault? {
        if (used.any {
                it.request == key.request || it.permit == key.permit || it.reservation == key.reservation ||
                    (it.scope.job == key.scope.job && it.scope.operation == key.scope.operation &&
                        it.purpose == key.purpose)
            }) return Fault.REPLAY
        if (maximum !in 1..available) return Fault.BUDGET
        used.add(key)
        available -= maximum
        held[key] = maximum
        afterReserve()
        return null
    }
    @Synchronized override fun settle(key: Binding, actual: Long): Boolean {
        val maximum = held[key] ?: return false
        if (actual !in 0..maximum) return false
        held.remove(key)
        available += maximum - actual
        return true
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
    fun event(e: Event) = gateway.receive(key, e)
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
                assertFalse(gateway.settle(other, 1))
                assertEquals(Fault.STALE, gateway.receive(other, Event.End("""{"SUGGEST":"none"}""", 1)).fault)
                assertNull(answer("click:7").advice)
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
        assertFalse(gateway.settle(key, 7))
        assertFalse(gateway.settle(key, -1))
        assertTrue(gateway.settle(key, 3))
        assertFalse(gateway.settle(key, 0))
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
        Trial().apply { accept(); clock.tick = 9; assertEquals(Fault.CLOCK, gateway.status().fault) }
        Trial().apply { accept(); clock.tick = 30; assertEquals(Fault.IDLE, answer("none").fault) }
        Trial().apply {
            accept()
            for (i in 1..5) {
                clock.tick += 15
                assertEquals(Stage.ACCEPTED, event(Event.Progress(i)).stage)
            }
            clock.tick = 100
            assertEquals(Fault.OVERALL, answer("none").fault)
            assertEquals(1, transport.cancelled)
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
                assertEquals(1, transport.cancelled)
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
        assertTrue(gateway.settle(key, 4))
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
            assertEquals(0, transport.cancelled)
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
