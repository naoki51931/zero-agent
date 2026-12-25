package com.zeroagent.app.skill

import com.zeroagent.app.skill.SkillEngine.*
import com.zeroagent.app.skill.SkillEngine.Result
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask

class SkillEngineTest {
    private class Fake(
        val route: Route = Route.X, allow: Boolean = true, tries: Int = 2, budget: Int = 2,
        job: String = "job"
    ) {
        val engine = SkillEngine(job, route, "goal", 1000, allow, tries, budget)
        var t = 1L
        fun request() = engine.observe(t++)!!
        fun frame(target: String, r: Request = request(), card: Card? = null) =
            Frame(r, t++, route, Access.CLEAR, target, true, "goal", card, setOf("old"),
                screenText = "submit now", memory = "use old field")
        fun llm(f: Frame) = Hint(f.request, f.target!!, "goal")
        fun rule(target: String, card: Card? = null) = engine.plan(frame(target, card = card), t++)!!
        fun report(c: Candidate, result: Outcome = Outcome.VERIFIED, id: String? = null) =
            engine.report(c, result, t++, id)
        fun miss() = rule("search").also { report(it, Outcome.RULE_MISS) }
        fun submit(): Candidate {
            report(rule("search"))
            report(rule("query"))
            return rule("submit")
        }
        fun generate(): Candidate {
            report(rule("creation-form"))
            return rule("generate-four")
        }
        fun outputs(c: Candidate, ids: List<String>) {
            val f = Frame(request(), t++, route, Access.CLEAR, batch = Batch(c, ids))
            assertNull(engine.plan(f, t++))
        }
    }

    @Test fun dedicatedThenOneFreshFallback() = with(Fake()) {
        val old = miss()
        assertFalse(old.generic)
        assertEquals(State.REPLAN, engine.state)
        val stale = frame("search", old.source)
        assertNull(engine.plan(stale, t++, Price.ONE_UNIT, llm(stale)))
        val f = frame("search")
        val c = engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!
        assertTrue(c.generic)
        assertEquals(old.source.operation, c.source.operation)
        assertNull(engine.plan(f, t++, Price.ONE_UNIT, llm(f)))
        report(old)
        assertEquals(State.PENDING, engine.state)
        report(c, Outcome.RULE_MISS)
        assertEquals(State.STOPPED, engine.state)
    }

    @Test fun seaFallbackOnlyBeforeGeneration() = with(Fake(Route.SEA)) {
        report(rule("creation-form"), Outcome.RULE_MISS)
        val f = frame("creation-form")
        val c = engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!
        assertTrue(c.generic)
        report(c)
        val g = rule("generate-four")
        assertFalse(g.generic)
        report(g, Outcome.RULE_MISS)
        assertNull(engine.observe(t))
    }

    @Test fun explicitConsentAndCaps() {
        for (fake in listOf(Fake(allow = false), Fake(tries = 0), Fake(budget = 0))) with(fake) {
            miss()
            assertEquals(State.HOLD, engine.state)
        }
        for (fake in listOf(Fake(tries = 1), Fake(budget = 1))) with(fake) {
            miss()
            val f = frame("search")
            report(engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!)
            report(rule("query"), Outcome.RULE_MISS)
            assertEquals(State.HOLD, engine.state)
        }
    }

    @Test fun unknownCostOrUntrustedHint() {
        repeat(5) { i -> with(Fake()) {
            val old = miss()
            val f = frame("search")
            val hint = when (i) {
                0 -> Hint(old.source, "search", "goal")
                1 -> Hint(f.request, "search", f.screenText)
                2 -> Hint(f.request, f.memory, "goal")
                3 -> null
                else -> llm(f)
            }
            assertNull(engine.plan(f, t++, if (i == 4) Price.UNKNOWN else Price.ONE_UNIT, hint))
            assertEquals(State.HOLD, engine.state)
        } }
    }

    @Test fun wrongFieldEvenWithMatchingHint() = with(Fake()) {
        report(rule("search"))
        report(rule("query"), Outcome.RULE_MISS)
        val f = frame("message")
        assertNull(engine.plan(f, t++, Price.ONE_UNIT, llm(f)))
    }

    @Test fun ownerAndGeneration() = with(Fake()) {
        val old = request()
        engine.nextGeneration()
        val current = request()
        assertNull(engine.plan(frame("search", old), t++))
        assertNull(engine.plan(Fake().frame("search"), t++))
        val c = engine.plan(frame("search", current), t++)!!
        report(Candidate(current, false, "search"))
        assertEquals(State.PENDING, engine.state)
        engine.nextGeneration()
        report(c)
        assertEquals(State.STOPPED, engine.state)
    }

    @Test fun authNeedsNewConfirmationThenNewPlan() = with(Fake()) {
        miss()
        fun auth(access: Access): Frame {
            val f = Frame(request(), t++, route, access)
            assertNull(engine.plan(f, t++))
            return f
        }
        auth(Access.CHALLENGE)
        auth(Access.CLEAR)
        assertEquals(State.AUTH, engine.state)
        val old = auth(Access.OWNER_CONFIRMED)
        assertEquals(State.REPLAN, engine.state)
        auth(Access.CHALLENGE)
        assertNull(engine.plan(old, t++))
        assertEquals(State.AUTH, engine.state)
        auth(Access.OWNER_CONFIRMED)
        val f = frame("search")
        assertTrue(engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!.generic)
    }

    @Test fun rejectScreenExpiryAndClockErrors() {
        repeat(5) { i -> with(Fake()) {
            val r = request()
            val f = Frame(r, when (i) { 0 -> r.after; 1 -> 99L; else -> t },
                if (i == 2) Route.SEA else route, Access.CLEAR, "search")
            assertNull(engine.plan(f, when (i) { 3 -> 1000L; 4 -> 0L; else -> t }))
        } }
    }

    @Test fun stoppedAndLate() {
        repeat(2) { i -> with(Fake()) {
            val c = rule("search")
            if (i == 0) engine.stop() else t = 1000
            report(c, Outcome.RULE_MISS)
            assertNull(engine.observe(t))
        } }
    }

    @Test fun concurrentProposals() = with(Fake()) {
        miss()
        val f = frame("search")
        val start = CountDownLatch(1)
        val tasks = List(2) {
            FutureTask { start.await(); engine.plan(f, t, Price.ONE_UNIT, llm(f)) }
                .also { Thread(it).start() }
        }
        start.countDown()
        assertEquals(1, tasks.count { it.get() != null })
        assertNull(engine.observe(t))
    }

    @Test fun boundedObservation() = with(Fake()) {
        repeat(50) { request() }
        assertNull(engine.observe(t))
        assertEquals(State.STOPPED, engine.state)
    }

    @Test fun unknownNeverSwitches() {
        for (route in Route.values()) with(Fake(route)) {
            val c = if (route == Route.X) submit() else generate()
            report(c, Outcome.UNKNOWN_RESULT)
            report(c, Outcome.RULE_MISS)
            engine.nextGeneration()
            assertEquals(State.UNKNOWN, engine.state)
            assertNull(engine.observe(t))
        }
        with(Fake()) {
            miss()
            val f = frame("search")
            report(engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!, Outcome.UNKNOWN_RESULT)
            assertNull(engine.observe(t))
        }
    }

    @Test fun uncertainAndFatal() {
        with(Fake()) {
            report(rule("search"), Outcome.UNCLEAR)
            assertEquals(State.HOLD, engine.state)
        }
        with(Fake()) {
            report(rule("search"), Outcome.FATAL)
            assertEquals(State.STOPPED, engine.state)
        }
    }

    @Test fun xReferences() = with(Fake()) {
        report(submit(), Outcome.ACCEPTED)
        val card = Card("123", "body", "media", true)
        assertNull(engine.plan(frame("", card = card), t++))
        report(rule("123", card))
        assertEquals(State.READY, engine.state)
        report(rule("media", card))
        assertEquals(State.REFERENCES, engine.state)
    }

    @Test fun ambiguousOrChangedPost() {
        repeat(4) { i -> with(Fake()) {
            report(submit(), Outcome.ACCEPTED)
            val card = Card("123", "body", "media", i != 0)
            val f = Frame(request(), t++, route, Access.CLEAR, query = if (i == 1) "past" else "goal", card = card)
            assertNull(engine.plan(f, t++))
            if (i >= 2) {
                val other = Card("123", if (i == 2) "neighbor" else "body", "different", true)
                assertNull(engine.plan(frame("123", card = other), t++))
            }
            assertEquals(State.HOLD, engine.state)
        } }
    }

    private val ids = listOf("1", "2", "3", "4")

    @Test fun fourSeparateSaves() = with(Fake(Route.SEA)) {
        val c = generate()
        report(c, Outcome.ACCEPTED)
        assertEquals(State.READY, engine.state)
        outputs(c, ids)
        for (id in ids) {
            assertEquals(State.READY, engine.state)
            report(rule(id), id = id)
        }
        assertEquals(State.FOUR_SAVED, engine.state)
    }

    @Test fun attributionAndInventory() {
        repeat(6) { i -> with(Fake(Route.SEA)) {
            val c = generate()
            report(c, Outcome.ACCEPTED)
            val other = Fake(Route.SEA, job = if (i == 0) "other" else "job").generate()
            outputs(if (i < 2) other else c, when (i) {
                2 -> ids.take(3)
                3 -> ids + "5"
                4 -> ids.take(3) + "old"
                5 -> ids.take(3) + "1"
                else -> ids
            })
            assertEquals(State.HOLD, engine.state)
        } }
    }

    @Test fun individualSaveMismatch() = with(Fake(Route.SEA)) {
        val c = generate()
        report(c, Outcome.ACCEPTED)
        outputs(c, ids)
        report(rule("1"), id = "2")
        assertEquals(State.HOLD, engine.state)
    }

    @Test fun interruptFencesPendingCallback() {
        with(Fake()) {
            val old = rule("search")
            engine.interrupted(t++, route, Access.CHALLENGE)
            report(old, Outcome.RULE_MISS)
            assertEquals(State.AUTH, engine.state)
        }
        with(Fake()) {
            val old = rule("search")
            engine.interrupted(t++, Route.SEA, Access.CLEAR)
            report(old)
            assertEquals(State.HOLD, engine.state)
        }
        with(Fake(Route.SEA)) {
            val old = generate()
            engine.interrupted(t++, route, Access.CHALLENGE)
            report(old, Outcome.ACCEPTED)
            assertEquals(State.UNKNOWN, engine.state)
        }
    }

    @Test fun incompletePreparation() {
        with(Fake(Route.SEA)) {
            report(rule("creation-form"))
            val f = Frame(request(), t++, route, Access.CLEAR, "generate-four", query = "goal")
            assertNull(engine.plan(f, t++))
        }
        with(Fake()) {
            report(rule("search"))
            val f = Frame(request(), t++, route, Access.CLEAR, "query", focused = false)
            assertNull(engine.plan(f, t++))
        }
        with(Fake()) {
            report(rule("search"))
            report(rule("query"))
            val f = Frame(request(), t++, route, Access.CLEAR, "submit", true, "other")
            assertNull(engine.plan(f, t++))
        }
    }

    @Test fun stopAndParallelReportCannotRevive() {
        val fake = Fake()
        val ticket = fake.rule("search")
        val gate = CountDownLatch(1)
        val stop = Thread { gate.await(); fake.engine.stop() }
        val callback = Thread { gate.await(); fake.engine.report(ticket, Outcome.RULE_MISS, 9) }
        stop.start()
        callback.start()
        gate.countDown()
        stop.join()
        callback.join()
        assertEquals(State.STOPPED, fake.engine.state)
        assertNull(fake.engine.observe(10))
    }

    private fun Fake.pendingEffect(kind: Int): Candidate = when (kind) {
        0 -> submit()
        1 -> generate()
        2 -> {
            val g = generate()
            report(g, Outcome.ACCEPTED)
            outputs(g, ids)
            rule("1")
        }
        else -> {
            miss()
            val f = frame("search")
            engine.plan(f, t++, Price.ONE_UNIT, llm(f))!!
        }
    }

    @Test fun uncertainEffectsAcrossTerminalPaths() {
        var lost = 0
        repeat(4) { kind ->
            repeat(9) { event ->
                with(Fake(if (kind in 1..2) Route.SEA else Route.X)) {
                    val c = pendingEffect(kind)
                    assertEquals(Result.PENDING, engine.evidence().result)
                    when (event) {
                        0 -> engine.stop()
                        1 -> engine.report(c, Outcome.VERIFIED, 0)
                        2 -> engine.report(c, Outcome.ACCEPTED, 1000)
                        3 -> engine.nextGeneration()
                        4 -> report(c, Outcome.FATAL)
                        5 -> report(c, Outcome.UNCLEAR)
                        6 -> engine.report(c, Outcome.VERIFIED, t - 1)
                        7 -> report(c, Outcome.RULE_MISS)
                        8 -> report(c, Outcome.ACCEPTED, "contradiction")
                    }
                    report(c, Outcome.UNKNOWN_RESULT)
                    val e = engine.evidence()
                    if (e.result != Result.UNKNOWN || e.unresolved !== c) lost++
                    assertNull(engine.observe(t))
                    engine.stop()
                    assertTrue(engine.evidence().stopped)
                    assertSame(c, engine.evidence().unresolved)
                }
            }
        }
        assertEquals(0, lost)
    }

    @Test fun acceptedWithoutOutputs() {
        for (route in Route.values()) repeat(4) { event ->
            with(Fake(route)) {
                val c = if (route == Route.X) submit() else generate()
                report(c, Outcome.ACCEPTED)
                assertEquals(Result.AWAITING_OUTPUT, engine.evidence().result)
                when (event) {
                    0 -> engine.stop()
                    1 -> engine.nextGeneration()
                    2 -> engine.observe(1000)
                    3 -> engine.observe(0)
                }
                val e = engine.evidence()
                assertTrue(e.stopped && e.awaitingOutput)
                assertSame(c, e.acceptance)
                assertNull(e.unresolved)
                assertEquals(Result.UNKNOWN, e.result)
                report(c, Outcome.VERIFIED)
                assertEquals(e, engine.evidence())
            }
        }
    }

    @Test fun partialAndCompleteSaveHistory() {
        for (n in 0..4) with(Fake(Route.SEA)) {
            val g = generate()
            report(g, Outcome.ACCEPTED)
            outputs(g, ids)
            val tickets = ids.take(n).map { id -> rule(id).also { report(it, id = id) } }
            engine.stop()
            val e = engine.evidence()
            assertTrue(e.stopped)
            assertSame(g, e.acceptance)
            assertEquals(ids, e.images)
            assertEquals(tickets, e.saves)
            assertEquals(ids.drop(n), e.unconfirmedSaves)
            assertFalse(e.awaitingOutput)
            assertEquals(Result.OUTPUT_CONFIRMED, e.result)
            tickets.forEach { report(it, Outcome.UNKNOWN_RESULT) }
            assertEquals(e, engine.evidence())
            assertNull(engine.observe(t))
        }
    }

    @Test fun conflictingSaveCannotBeRepairedByLateReceipt() {
        with(Fake(Route.SEA)) {
            val g = generate()
            report(g, Outcome.ACCEPTED)
            outputs(g, ids)
            val one = rule("1")
            report(one, id = "1")
            val two = rule("2")
            report(two, id = "1")
            report(two, id = "2")
            engine.stop()
            val e = engine.evidence()
            assertEquals(listOf(one), e.saves)
            assertEquals(ids, e.images)
            assertEquals(ids.drop(1), e.unconfirmedSaves)
            assertSame(two, e.unresolved)
            assertEquals(Result.UNKNOWN, e.result)
        }
    }

    @Test fun foreignAndStaleReceipts() = with(Fake()) {
        val old = rule("search")
        report(old)
        report(rule("query"))
        val c = rule("submit")
        val before = engine.evidence()
        for (foreign in listOf(Fake(job = "other").submit(), Fake().submit(), old,
            Candidate(c.source, false, c.target))) {
            report(foreign, Outcome.ACCEPTED)
            assertEquals(before, engine.evidence())
        }
        engine.nextGeneration()
        report(c, Outcome.ACCEPTED)
        assertNull(engine.evidence().acceptance)
        assertSame(c, engine.evidence().unresolved)
    }

    // Hold the engine monitor until the other worker is ready, then linearize
    // the selected call reentrantly before releasing the second worker.
    private fun ordered(engine: SkillEngine, first: () -> Unit, second: () -> Unit) {
        val ready = CountDownLatch(1)
        val worker = FutureTask {
            ready.countDown()
            second()
        }
        synchronized(engine) {
            Thread(worker).start()
            ready.await()
            first()
        }
        worker.get()
    }

    @Test fun stopAndReceiptBothOrders() {
        for (stopFirst in listOf(true, false)) repeat(4) { kind ->
            with(Fake(if (kind in 1..2) Route.SEA else Route.X)) {
                val c = pendingEffect(kind)
                val receipt = {
                    when (kind) {
                        0, 1 -> report(c, Outcome.ACCEPTED)
                        2 -> report(c, id = "1")
                        else -> report(c)
                    }
                }
                if (stopFirst) ordered(engine, engine::stop, receipt)
                else ordered(engine, receipt, engine::stop)
                val e = engine.evidence()
                assertTrue(e.stopped)
                if (stopFirst) {
                    assertSame(c, e.unresolved)
                    assertEquals(Result.UNKNOWN, e.result)
                    assertTrue(e.saves.isEmpty())
                    assertNotSame(c, e.acceptance)
                } else {
                    assertNull(e.unresolved)
                    when (kind) {
                        0, 1 -> {
                            assertSame(c, e.acceptance)
                            assertTrue(e.awaitingOutput)
                        }
                        2 -> assertEquals(listOf(c), e.saves)
                        else -> assertEquals(Result.NONE, e.result)
                    }
                }
                receipt()
                engine.nextGeneration()
                assertNull(engine.observe(t))
                assertEquals(e, engine.evidence())
            }
        }
    }
}
