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
        val ticket = issuer.replace(base)!!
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
        for (s in listOf(base.copy(job = 0), base.copy(generation = -1), base.copy(operation = 0),
            base.copy(request = 0), base.copy(window = 0), base.copy(version = 0),
            base.copy(epoch = 0), base.copy(start = -1), base.copy(expires = 0))) {
            assertNull(f.issuer.replace(s))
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
            assertNull(f.reader.lastCommit())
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
                f.issuer.stop()
            })
            val prefix = reference.take(reference.indexOf(point) + 1)
            val cleanup = if (point.startsWith("root") || point.startsWith("scan"))
                listOf("release" + point.last()) else emptyList()
            assertEquals(prefix + cleanup, f.trace)
            assertNull(f.reader.lastCommit())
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
            assertNull(paused(f, "clock5") { f.issuer.stop() })
            assertNull(f.reader.lastCommit())
            assertEquals(listOf(2, 1, 5), f.counts())
            val g = Feed()
            val result = paused(g, "clock5") { assertNull(g.run()) }
            assertNotNull(result)
            g.issuer.stop()
            assertEquals(listOf(2, 1, 5), g.counts())
            assertSame(result, g.reader.lastCommit())
            assertSame(g.ticket, result!!.ticket)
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
                f.issuer.stop()
                f.issuer.replace(changed)
                f.issuer.replace(base)
                fresh = f.issuer.replace(base.copy(job = 11, generation = 12, request = 13))!!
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
                assertNull(f.reader.lastCommit())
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
                    "ABA" -> { f.issuer.replace(base.copy(epoch = 9)); f.issuer.replace(base) }
                    "field" -> f.state = base.copy(field = Any())
                    "swap" -> f.issuer.replace(base.copy(job = 10))
                }
                if (it == "clock5" && gap == "stop") f.issuer.stop()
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
                                if (old) f.state = base.copy(expires = 99) else f.issuer.stop()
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
}
