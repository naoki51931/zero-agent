package com.zeroagent.app

import com.zeroagent.app.ReadSession.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ReadSessionTest {
    private val base = Scope(1, 2, 3, 4, 5, 6, 7, Any(), 0, 5)

    private class Judge {
        var calls = 0
        var hook = {}
        fun compare(a: String, b: String): String? {
            calls++
            hook()
            return a.takeIf { a == b && a != "blocked" }
        }
    }

    private inner class Feed : Source<String> {
        val judge = Judge()
        val issuer = Issuer(this, judge::compare)
        val reader = issuer.reader
        val ticket = issuer.replace(1, base)!!
        @Volatile var sourceLive = true
        var state = base
        var captures = listOf(ticket.first, ticket.second)
        val origins = listOf(Any(), Any())
        var times = listOf(1L, 2L, 2L, 3L, 3L)
        var checks = 0
        var clocks = 0
        var reads = 0
        var releases = 0
        var hook: (String) -> Unit = {}
        var label = "ja"
        var fault = ""
        var at = 2
        val trace = mutableListOf<String>()
        fun hit(name: String) {
            trace.add(name)
            hook(name)
        }
        init { judge.hook = { hit("judge") } }
        override fun current(): Scope {
            hit("current${++checks}")
            return state
        }
        override fun clock(): Long {
            val t = times[clocks++]
            hit("clock$clocks")
            return t
        }
        override fun acquire(): Root<String> {
            val n = ++reads
            val defect = if (n == at) fault else ""
            val supplied = captures[n - 1]
            val stamp = state
            hit("root$n")
            return object : Root<String> {
                override fun scan(): Proof<String>? {
                    hit("scan$n")
                    if (defect == "missing") return null
                    val scope = when (defect) {
                        "equal" -> stamp.copy()
                        "window" -> stamp.copy(window = 1)
                        "version" -> stamp.copy(version = 1)
                        "epoch" -> stamp.copy(epoch = 1)
                        "generation" -> stamp.copy(generation = 1)
                        "job" -> stamp.copy(job = 2)
                        "request" -> stamp.copy(request = 1)
                        else -> stamp
                    }
                    return Proof(
                        when (defect) {
                            "copy" -> Capture()
                            "reuse" -> captures.first()
                            else -> supplied
                        }, scope, if (defect == "field") Any() else stamp.field,
                        origins[if (defect == "origin") 0 else n - 1],
                        defect != "partial",
                        when (defect) {
                            "blocked" -> "blocked"
                            "changed" -> "en"
                            else -> label
                        }
                    )
                }
                override fun release(): Boolean {
                    releases++
                    hit("release$n")
                    return defect != "release"
                }
            }
        }
        fun run() = reader.run(ticket, true)
        fun counts() = listOf(reads, judge.calls, clocks)
    }

    @Test fun issuanceAndIdentity() {
        val f = Feed()
        val other = Feed()
        assertNull(f.reader.run(f.ticket))
        data class Copy(val scope: Scope) : Ticket
        assertNull(f.reader.run(Copy(base).copy(), true))
        assertNull(f.reader.run(object : Ticket {}, true))
        assertNull(other.reader.run(f.ticket, true))
        assertNull(f.reader.run(other.ticket, true))
        for ((i, s) in listOf(base.copy(job = 0), base.copy(generation = -1), base.copy(operation = 0),
            base.copy(request = 0), base.copy(window = 0), base.copy(version = 0),
            base.copy(epoch = 0), base.copy(start = -1), base.copy(expires = 0)).withIndex()) {
            assertNull(f.issuer.replace(2L + i, s))
            assertNull(f.run())
        }
        assertEquals(listOf(0, 0, 0), f.counts())
        assertEquals(f.counts(), other.counts())
        other.hook = { assertNull(other.run()) }
        assertNotNull(other.run())
        assertNull(other.run())
        assertEquals(listOf(2, 1, 5), other.counts())
    }

    @Test fun independentProofAndClock() {
        for (bad in listOf("equal", "field", "copy", "reuse", "origin", "partial", "release", "missing")) {
            val f = Feed()
            f.fault = bad
            assertNull(f.run())
            assertEquals(2, f.releases)
            assertEquals(0, f.judge.calls)
        }
        val a = Feed()
        a.captures = Feed().captures
        assertNull(a.run())
        assertEquals(listOf(1, 0, 1), a.counts())
        val b = Feed()
        b.state = base.copy()
        assertNull(b.run())
        assertEquals(listOf(0, 0, 0), b.counts())
        val results = (1L..5L).map {
            val f = Feed()
            f.times = listOf(2, 2, it, it, it)
            f.run() != null
        }
        assertEquals(listOf(false, false, true, true, false), results)
        for (end in listOf(2L, 5L)) {
            val f = Feed()
            f.times = f.times.take(4) + end
            assertNull(f.run())
            assertNull(f.reader.audit(f.ticket))
        }
    }

    private fun paused(f: Feed, point: String, action: () -> Unit): Record<String>? {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        f.hook = {
            if (it == point) {
                entered.countDown()
                check(resume.await(5, SECONDS))
            }
        }
        val work = FutureTask { f.run() }
        thread(isDaemon = true) { work.run() }
        try {
            assertTrue(entered.await(5, SECONDS))
            action()
        } finally {
            resume.countDown()
        }
        return work.get(5, SECONDS)
    }

    @Test fun stopAtEveryCallback() {
        val reference = Feed().apply { run() }.trace
        for (point in reference) {
            val f = Feed()
            assertNull(paused(f, point) {
                assertNull(f.run())
                f.issuer.stop(2)
            })
            val prefix = reference.take(reference.indexOf(point) + 1)
            val cleanup = if (point.startsWith("root") || point.startsWith("scan"))
                listOf("release" + point.last()) else emptyList()
            assertEquals(prefix + cleanup, f.trace)
            assertNull(f.reader.audit(f.ticket))
        }
    }

    @Test fun splitOrders() {
        for (stopFirst in listOf(true, false)) repeat(100) {
            val f = Feed()
            val gate = CountDownLatch(1)
            val resume = CountDownLatch(1)
            f.hook = {
                if (it == "clock5") {
                    gate.countDown()
                    check(resume.await(5, SECONDS))
                }
            }
            val work = FutureTask { split(f) }
            thread(isDaemon = true) { work.run() }
            assertTrue(gate.await(5, SECONDS))
            // Source-side stop alone cannot invalidate the independent publish check.
            if (stopFirst) f.sourceLive = false
            resume.countDown()
            assertEquals("ja", work.get(5, SECONDS))
            if (!stopFirst) f.sourceLive = false
            assertEquals(listOf(2, 1, 5), f.counts())
        }
    }

    @Test fun orderedRaces() {
        repeat(100) {
            val f = Feed()
            assertNull(paused(f, "clock5") { f.issuer.stop(2) })
            assertNull(f.reader.audit(f.ticket))
            assertEquals(listOf(2, 1, 5), f.counts())
            val g = Feed()
            val result = paused(g, "clock5") { assertNull(g.run()) }
            assertNotNull(result)
            g.issuer.stop(2)
            assertEquals(listOf(2, 1, 5), g.counts())
            assertEquals(result!!.tick, g.reader.audit(g.ticket)!!.tick)
            assertSame(g.ticket, result.ticket)
            assertEquals("ja", result.decision)
            assertEquals(3L, result.tick)
        }
        println("stop-first=0/100 commit-first=100/100")
    }

    @Test fun replacementAndOldFinally() {
        for (changed in listOf(base.copy(job = 8), base.copy(generation = 8), base.copy(window = 8),
            base.copy(version = 8), base.copy(epoch = 8), base.copy(field = Any()), base.copy())) {
            val f = Feed()
            lateinit var fresh: Pairing
            assertNull(paused(f, "release1") {
                f.issuer.stop(2)
                f.issuer.replace(3, changed)
                f.issuer.replace(1, base)
                fresh = f.issuer.replace(4, base.copy(job = 11, generation = 12, request = 13))!!
            })
            assertNull(f.run())
            assertEquals(listOf(1, 0, 1), f.counts())
            f.state = fresh.scope
            f.reads = 0
            f.clocks = 0
            f.captures = listOf(fresh.first, fresh.second)
            assertNotNull(f.reader.run(fresh, true))
        }
    }

    @Test fun failuresConsumeTicket() {
        for (point in Feed().apply { run() }.trace) {
            for (interrupt in listOf(false, true)) {
                val f = Feed()
                f.hook = { if (it == point) {
                    if (interrupt) throw InterruptedException() else error("offline")
                } }
                assertNull(f.run())
                assertEquals(interrupt, Thread.interrupted())
                val before = f.counts()
                assertNull(f.run())
                assertEquals(before, f.counts())
                assertNull(f.reader.audit(f.ticket))
            }
        }
    }

    // Deliberately broken bridge. The two local checks can each succeed even
    // though the detached values cross a boundary with no shared reservation.
    private fun split(f: Feed, gap: String = ""): String? {
        var grantLive = true

        var previous = 0L
        fun read(index: Int): String? {
            if (!f.sourceLive || !grantLive) return null
            val local = f.current()
            if (local.expires != base.expires) return null
            val before = f.clock()
            if (before < previous || before >= base.expires) return null
            val root = f.acquire()
            val p = try { root.scan() } finally { if (!root.release()) return null }
            if (p == null || !p.complete || p.scope !== local || p.field !== local.field ||
                p.capture !== f.captures[index]) return null
            if (f.current() !== local) return null
            val now = f.clock()
            if (now < before || now >= base.expires || index == 1 && now <= previous) return null
            previous = now
            return p.value
        }
        val a = read(0) ?: return null
        when (gap) {
            "equal" -> f.state = base.copy()
            "issuer" -> f.captures = Feed().captures
            "ABA" -> { f.state = base.copy(epoch = 9); f.state = base }
            "field" -> f.state = base.copy(field = Any())
            "swap" -> f.state = base.copy(job = 10)
        }
        val b = read(1) ?: return null
        val result = f.judge.compare(a, b) ?: return null
        if (f.current().expires != base.expires) return null
        val adapterNow = f.clock()
        if (adapterNow >= base.expires) return null
        if (gap == "stop") f.sourceLive = false // source revoke returns before grant revoke
        val published = if (grantLive) result else null
        grantLive = false
        return published
    }

    @Test fun splitGapsAndUnreportedAba() {
        for (gap in listOf("stop", "equal", "issuer", "ABA", "field", "swap", "clock")) {
            val old = Feed()
            val f = Feed()
            if (gap == "clock") {
                old.times = old.times.take(4) + 1L
                f.times = old.times
            }
            assertNotNull(split(old, gap))
            f.hook = {
                if (it == "release1") when (gap) {
                    "equal" -> f.state = base.copy()
                    "issuer" -> f.captures = Feed().captures
                    "ABA" -> { f.issuer.replace(2, base.copy(epoch = 9)); f.issuer.replace(1, base) }
                    "field" -> f.state = base.copy(field = Any())
                    "swap" -> f.issuer.replace(2, base.copy(job = 10))
                }
                if (it == "clock5" && gap == "stop") f.issuer.stop(2)
            }
            assertNull(f.run())
            println("$gap split=${old.counts()} single=${f.counts()}")
        }
        val silent = Feed()
        silent.hook = {
            if (it == "release1") {
                silent.state = base.copy(epoch = 9)
                silent.state = base
            }
        }
        assertNotNull(silent.run()) // impossible to detect an unreported round trip
    }

    private data class Case(val label: String, val defect: String = "", val at: Int = 2)

    @Test fun expectationReplay() {
        val normal = "ja en both empty title query quoted colon matching emptyId emptyJa emptyEn hiddenLogin"
        val labels = "wrong mixed conflict hidden body password focused editable foreign dual desc id titleDesc none"
        val blocked = "compose composer content dm message secret password login signup signin"
        val frames = "field field changed package background lock notification auth window version epoch generation job request query copy"
        val adapter = normal.split(" ").map { Case(it) } +
            labels.split(" ").map { Case(it, "blocked", 1) } +
            blocked.split(" ").flatMap { listOf(Case(it, "blocked", 1), Case(it, "blocked")) } +
            frames.split(" ").map { Case(it, when (it) {
                "package", "background", "lock", "notification", "auth", "query" -> "partial"
                else -> it
            }) } +
            listOf(1, 2).flatMap { listOf(Case("noCapture", "missing", it), Case("incomplete", "partial", it)) } +
            "copy reuse expired reverse tie".split(" ").map {
                Case(it, it)
            } +
            (1..4).flatMap { listOf(Case("stop", "invalidate", it), Case("withdraw", "invalidate", it)) }
        val extra = listOf(Case("live", "partial"), Case("consent", "partial"))
        val tree = "en ja emptyEn emptyJa wide hiddenParent".split(" ").map { Case(it) } +
            "window wideBlock depth hole hiddenBlock cycle shared drift".split(" ").map {
                Case(it, if (it == "window") it else "partial", 1)
            }
        for ((cases, expected) in listOf(adapter to 13, tree to 6, extra to 0)) {
            assertEquals(when (expected) { 13 -> 80; 6 -> 14; else -> 2 }, cases.size)
            for (old in listOf(true, false)) {
                var rejected = 0
                var unsafe = 0
                val totals = IntArray(3)
                cases.forEachIndexed { i, c ->
                    val f = Feed()
                    f.label = c.label
                    f.at = c.at
                    f.fault = c.defect
                    when (c.defect) {
                        "invalidate" -> f.hook = {
                            if (it == "current${c.at}") {
                                if (old) f.state = base.copy(expires = 99) else f.issuer.stop(2)
                            }
                        }
                        "expired" -> f.times = listOf(1, 2, 2, 5, 5)
                        "reverse" -> f.times = listOf(1, 2, 2, 1, 3)
                        "tie" -> f.times = listOf(1, 2, 2, 2, 3)
                    }
                    val answer = if (old) split(f) else f.run()?.decision
                    if (i < expected && answer != c.label) rejected++
                    if (i >= expected && answer != null) unsafe++
                    f.counts().forEachIndexed { k, v -> totals[k] += v }
                }
                println("cases=${cases.size} split=$old rejected=$rejected unsafe=$unsafe calls=${totals.toList()}")
                assertEquals(0, rejected)
                assertEquals(0, unsafe)
            }
        }
    }

    private fun Feed.bind(p: Pairing) {
        state = p.scope
        captures = listOf(p.first, p.second)
        reads = 0
        clocks = 0
        checks = 0
        releases = 0
        judge.calls = 0
        trace.clear()
    }

    @Test fun replayAfterStopOrCompletion() {
        for (stop in listOf(true, false)) for (copy in listOf(true, false)) {
            val f = Feed()
            if (stop) f.issuer.stop(2) else assertNotNull(f.run())
            val before = f.trace.toList()
            val s = if (copy) base.copy() else base
            for (revision in listOf(1L, 3L, 4L)) {
                assertNull(f.issuer.replace(revision, s))
                assertNull(f.run())
            }
            assertNull(f.issuer.replace(5, s.copy(window = 19, epoch = 10, field = Any())))
            assertEquals(before, f.trace)
        }
    }

    @Test fun limitsAndBackwards() {
        repeat(100) {
            val f = Feed()
            val next = f.issuer.replace(Long.MAX_VALUE - 1, base.copy(request = 5))!!
            for (r in listOf(Long.MIN_VALUE, -1, 0, 1, Long.MAX_VALUE - 2, Long.MAX_VALUE - 1)) {
                f.issuer.stop(r)
                assertNull(f.issuer.replace(r, base))
                assertNull(f.run())
            }
            assertTrue(f.trace.isEmpty())
            f.bind(next)
            assertNotNull(f.reader.run(next, true))
            val g = Feed()
            assertNull(g.issuer.replace(Long.MAX_VALUE, base.copy(job = 2)))
            assertNull(g.issuer.replace(Long.MIN_VALUE, base))
            assertNull(g.issuer.replace(2, base.copy(request = 5)))
            assertNull(g.run())
            assertTrue(g.trace.isEmpty())
        }
    }

    @Test fun legitimateTransitionsAndTicketAudit() {
        val f = Feed()
        var previous = f.ticket
        assertNotNull(f.run())
        val request = base.copy(request = 5)
        val operation = request.copy(operation = 4)
        val job = base.copy(job = 2)
        val screen = job.copy(window = 8, version = 9, epoch = 10, field = Any(), request = 5)
        val resume = screen.copy(request = 6)
        for ((revision, scope) in listOf(2L to request, 3L to operation, 4L to job,
            5L to screen, 7L to resume)) {
            if (scope === resume) f.issuer.stop(6)
            val p = f.issuer.replace(revision, scope)!!
            f.bind(p)
            var checked = false
            f.hook = {
                if (it == "scan1") {
                    assertEquals(previous.revision, f.reader.audit(previous)!!.revision)
                    assertNull(f.reader.audit(p))
                    assertNull(f.reader.audit(Feed().ticket))
                    checked = true
                }
            }
            assertNotNull(f.reader.run(p, true))
            assertTrue(checked)
            assertNull(f.reader.audit(previous))
            assertEquals(revision, f.reader.audit(p)!!.revision)
            previous = p
        }
    }

    @Test fun stopAndIssueOrders() {
        repeat(100) {
            for (oldFirst in listOf(false, true)) for (newFirst in listOf(false, true)) {
                val f = Feed()
                val old = if (oldFirst) f.issuer.replace(2, base.copy(request = 5))!! else null
                val next = base.copy(job = 2)
                if (!newFirst) f.issuer.stop(3)
                val p = f.issuer.replace(4, next)!!
                if (newFirst) f.issuer.stop(3)
                assertNull(f.issuer.replace(2, base.copy(request = 5)))
                assertNull(f.issuer.replace(4, base))
                f.issuer.stop(4)
                assertNull(f.reader.run(old, true))
                assertNull(f.run())
                assertTrue(f.trace.isEmpty())
                f.bind(p)
                assertNotNull(f.reader.run(p, true))
            }
            val g = Feed()
            g.issuer.stop(2)
            assertNull(g.issuer.replace(2, base.copy(job = 2)))
            assertNull(g.run())
            assertTrue(g.trace.isEmpty())
        }
    }

    @Test fun concurrentReplayAndStaleWorker() {
        repeat(100) {
            val f = Feed()
            lateinit var next: Pairing
            assertNull(paused(f, "scan1") {
                f.issuer.stop(3)
                next = f.issuer.replace(4, base.copy(job = 2))!!
                assertNull(f.issuer.replace(2, base))
                assertNull(f.run())
            })
            assertEquals(1, f.releases)
            assertEquals(listOf(1, 0, 1), f.counts())
            f.bind(next)
            f.hook = {}
            val gate = CountDownLatch(1)
            val rivals = List(4) {
                FutureTask {
                    check(gate.await(5, SECONDS))
                    check(f.issuer.replace(4, next.scope.copy()) == null)
                    f.reader.run(next, true)
                }.also { task -> thread(isDaemon = true) { task.run() } }
            }
            gate.countDown()
            assertEquals(1, rivals.count { it.get(5, SECONDS) != null })
            assertEquals(listOf(2, 1, 5), f.counts())
            assertEquals(4L, f.reader.audit(next)!!.revision)
        }
    }

    @Test fun cleanupPreservesInterruption() {
        for (case in 0..8) {
            val f = Feed()
            f.hook = {
                if (it == "scan1") when (case) {
                    0, 6 -> Thread.currentThread().interrupt()
                    1, 2 -> throw InterruptedException()
                }
                if (it == "release1") when (case) {
                    0, 1 -> Thread.interrupted()
                    2 -> { Thread.interrupted(); error("cleanup") }
                    3 -> throw InterruptedException()
                    4 -> error("release")
                    5 -> f.issuer.stop(2)
                    6 -> { f.issuer.stop(2); Thread.interrupted() }
                    7 -> Thread.currentThread().interrupt()
                    8 -> { Thread.currentThread().interrupt(); error("release") }
                }
            }
            val answer = f.run()
            val flagged = Thread.interrupted()
            assertNull("case $case", answer)
            assertEquals("case $case", case != 4 && case != 5, flagged)
            assertEquals(1, f.releases)
            assertEquals(listOf(1, 0, 1), f.counts())
            assertNull(f.reader.audit(f.ticket))
        }
    }
}
