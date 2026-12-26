package com.zeroagent.app

import com.zeroagent.app.XTreeSource.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class XTreeReviewTest {
    private val first = Any()
    private val second = Any()
    private val issued = Stamp(first, Any(), 1L, 2L, 3L, "com.twitter.android", true, true, true)

    private inner class H : Root<Any, Any> {
        var proof = issued
        var reads = 0
        var releases = 0
        var calls = 0
        val children = mutableListOf<H>()
        var afterString: () -> Unit = {}
        var afterChild: () -> Unit = {}
        var onRelease: () -> Unit = {}
        override fun attest() = proof
        override var password: Boolean? = false
        override var sensitive: Boolean? = false
        override var visible = true
        override val editable = false
        override val focused = false
        override val clickable = false
        private fun get(s: String = "") = s.also { if (++reads == 1) afterString() }
        override val resourceId get() = get()
        override val text get() = get("test")
        override val hint get() = get()
        override val description get() = get()
        override val count get() = children.size
        override fun child(index: Int) = children[index].also { calls++; afterChild() }
        override fun release() { releases++; onRelease() }
    }

    private inner class Rig {
        val root = H()
        var now = 2L
        var clocks = 0
        var checks = 0
        var roots = 0
        var currentHook: () -> Unit = {}
        var clockHook: () -> Unit = {}
        val owner = Owner(issued, second, 1, 5, {
            clocks++
            clockHook()
            now
        }) {
            checks++
            currentHook()
            root.proof
        }
        val source = XTreeSource(owner) { roots++; root }
        fun read(c: Any = first) = source.read(c, true)
    }

    private fun <T> async(block: () -> T) = FutureTask(block).also {
        thread(isDaemon = true) { it.run() }
    }

    @Test fun finalCallbackRace() {
        var early = 0
        var accepted = 0
        for (clock in listOf(false, true)) repeat(10) {
            val r = Rig()
            val started = CountDownLatch(1)
            val resume = CountDownLatch(1)
            var after = 0
            val hook = {
                if (r.root.releases == 1 && ++after == 2) {
                    started.countDown()
                    check(resume.await(5, SECONDS))
                }
            }
            if (clock) r.clockHook = hook else r.currentHook = hook
            val read = async { r.read() }
            assertTrue(started.await(5, SECONDS))
            val stopping = CountDownLatch(1)
            val stopped = CountDownLatch(1)
            val stop = async {
                stopping.countDown()
                r.owner.revoke()
                stopped.countDown()
            }
            assertTrue(stopping.await(5, SECONDS))
            try {
                if (stopped.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)) early++
            } finally { resume.countDown() }
            if (read.get(5, SECONDS) != null) accepted++
            stop.get(5, SECONDS)
            assertEquals(1, r.root.releases)
        }
        println("stop-before-resume=$early accepted=$accepted")
        assertEquals(20, early)
        assertEquals(0, accepted)
    }

    @Test fun publishFirst() {
        repeat(20) {
            val r = Rig()
            assertNotNull(async { r.read() }.get(5, SECONDS))
            async { r.owner.revoke() }.get(5, SECONDS)
            assertNull(r.read(second))
            assertEquals(1, r.roots)
        }
    }

    @Test fun reentryAndConcurrentClaims() {
        val r = Rig()
        var once = true
        r.currentHook = {
            if (once) {
                once = false
                assertNull(r.read())
                assertNull(r.read(second))
                assertTrue(async { r.read() == null && r.read(second) == null }.get(2, SECONDS))
            }
        }
        assertNotNull(r.read())
        assertEquals(1, r.roots)
    }

    @Test fun secondReservationExcludesBothCaptures() {
        val r = Rig()
        assertNotNull(r.read())
        r.now++
        r.root.proof = issued.copy(capture = second)
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        r.currentHook = {
            started.countDown()
            check(resume.await(5, SECONDS))
        }
        val result = async { r.read(second) }
        try {
            assertTrue(started.await(5, SECONDS))
            assertNull(async { r.read() }.get(2, SECONDS))
            assertNull(async { r.read(second) }.get(2, SECONDS))
        } finally { resume.countDown() }
        assertNotNull(result.get(5, SECONDS))
        assertEquals(2, r.roots)
        assertEquals(2, r.root.releases)
    }

    @Test fun ticks() {
        val outcomes = (1L..5L).map { tick ->
            val r = Rig()
            assertNotNull(r.read())
            r.root.proof = issued.copy(capture = second)
            r.now = tick
            (r.read(second) != null).also { assertTrue(r.roots <= 2) }
        }
        println("second ticks 1..5 after 2=$outcomes")
        assertEquals(listOf(false, false, true, true, false), outcomes)
    }

    @Test fun clockFailureAndOff() {
        val r = Rig()
        assertNull(r.source.read(first))
        assertEquals(0, r.clocks + r.checks + r.roots)
        r.clockHook = { error("clock") }
        assertNull(r.read())
        assertEquals(0, r.roots)
    }

    @Test fun invalidFinalClock() {
        for (change in 0..2) {
            val r = Rig()
            var after = 0
            r.clockHook = {
                if (r.root.releases == 1 && ++after == 2) {
                    when (change) {
                        0 -> error("clock")
                        1 -> r.now--
                        2 -> r.now = 5
                    }
                }
            }
            assertNull(r.read())
            assertEquals(1, r.roots)
            assertEquals(1, r.root.releases)
        }
    }

    @Test fun drift() {
        var accepted = 0
        val reads = mutableListOf<Int>()
        for (case in 0..8) {
            val r = Rig()
            val h = r.root
            val child = H()
            h.children.add(child)
            when (case) {
                0 -> h.afterChild = { h.children.add(H().apply { password = true }) }
                1 -> h.afterChild = { h.children.clear() }
                2 -> h.afterChild = { h.visible = false }
                3 -> {
                    h.visible = false
                    h.afterChild = { h.visible = true }
                }
                4 -> h.afterString = { h.password = true }
                5 -> h.afterString = { h.sensitive = true }
                6 -> h.afterString = { h.visible = false }
                7 -> r.currentHook = { if (h.reads == 1) h.sensitive = true }
                8 -> r.clockHook = { if (h.reads == 1) r.owner.revoke() }
            }
            if (r.read() != null) accepted++
            reads.add(h.reads)
            assertEquals(1, h.calls)
            assertEquals(1, child.releases)
            assertEquals(1, h.releases)
        }
        println("drift accepted=$accepted getters=$reads")
        assertEquals(0, accepted)
        assertEquals(listOf(0,0,0,0,1,1,1,1,1), reads)
    }

    @Test fun cleanupAndStop() {
        repeat(4) { case ->
            val r = Rig()
            val a = H()
            val b = H()
            r.root.children.addAll(listOf(a,b))
            when (case) {
                0 -> b.onRelease = { error("release") }
                1 -> b.onRelease = { throw InterruptedException() }
                2 -> r.root.afterChild = { r.owner.revoke() }
                3 -> {
                    b.onRelease = { Thread.currentThread().interrupt() }
                    a.onRelease = { Thread.interrupted() }
                }
            }
            assertNull(r.read())
            assertEquals(case == 1 || case == 3, Thread.interrupted())
            assertEquals(1, r.root.releases)
            assertEquals(1, a.releases)
            assertEquals(if (case == 2) 0 else 1, b.releases)
            assertEquals(if (case == 2) 1 else 2, r.root.calls)
        }
    }

    @Test fun cannotPublishRawList() {
        val r = Rig()
        assertNull(r.source.read(first))
        assertFalse(Owner::class.java.declaredMethods.any { it.returnType == Frame::class.java })
        val fake = Any()
        assertFalse(r.owner.reserve(fake, first))
        assertThrows(IllegalStateException::class.java) { r.owner.commit(fake, first) }
        assertTrue(Frame::class.java.declaredConstructors.none { ctor ->
            ctor.parameterTypes.any { it == List::class.java }
        })
        assertEquals(0, r.roots + r.clocks + r.checks)
    }
}
