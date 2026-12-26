package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node
import com.zeroagent.app.XTreeSource.*
import org.junit.Assert.*
import org.junit.Test

class XTreeSourceTest {
    // Mirrors #285: same ticket and field, structurally equal captures, distinct references.
    private class Field
    private data class Ticket(val request: Long, val field: Field)
    private data class Capture(val ticket: Ticket, val field: Field = ticket.field)
    private val field = Field()
    private val first = Capture(Ticket(Long.MAX_VALUE, field))
    private val last = first.copy()
    private val base = Stamp(first, field, Long.MAX_VALUE, 2L, 3L, "com.twitter.android", true, true, true)
    private val prefix = "com.twitter.android:id/"
    private fun heading(label: String = "Search results for cat", empty: Boolean = false) =
        Node(prefix + if (empty) "search_results_empty" else "search_results_header", text = label)

    private inner class H(val value: Node = Node()) : Root<Capture, Field> {
        val kids = mutableListOf<H?>()
        var proof = base
        var size: Int? = null
        var releases = 0
        var calls = 0
        val getters = IntArray(4)
        var onChild: () -> Unit = {}
        var onRelease: () -> Unit = {}
        var onAttest: () -> Unit = {}
        override fun attest() = proof.also { onAttest() }
        override var password: Boolean? = false
        override var sensitive: Boolean? = false
        override var visible = true
        override val editable = false
        override val focused = false
        override val clickable = false
        override val resourceId get() = value.resourceId.also { getters[0]++ }
        override val text get() = value.text.also { getters[1]++ }
        override val description get() = value.description.also { getters[2]++ }
        override val hint get() = value.hint.also { getters[3]++ }
        override val count get() = size ?: kids.size
        override fun child(index: Int) = kids[index].also { calls++; onChild() }
        override fun release() { releases++; onRelease() }
    }

    private inner class Rig(val root: H = H(heading())) {
        var state: Stamp<Capture, Field>? = base
        var now = 1L
        var clocks = 0
        var checks = 0
        var roots = 0
        var windowReleases = 0
        var trigger = 2
        var released = false
        var after = 0
        var hook: () -> Unit = {}
        val owner = Owner(base, last, 1, 10, { clocks++; now }) {
            checks++
            if (released && ++after == trigger) hook()
            state
        }
        val source = XTreeSource(owner) { roots++; root }
        fun read() = source.read(first, true)
    }

    @Test fun off() {
        val rig = Rig()
        assertNull(rig.source.read(first))
        assertEquals(0, rig.roots + rig.clocks + rig.checks + rig.root.getters.sum() + rig.root.releases)
    }

    @Test fun connection() {
        val rig = Rig()
        assertNull(rig.source.read(last, true))
        assertNull(rig.source.read(first.copy(), true))
        val a = rig.read()!!
        assertSame(first, a.stamp.capture)
        assertSame(field, a.stamp.field)
        assertEquals(Long.MAX_VALUE, a.stamp.window)
        assertNull(rig.read())
        val end = H(heading()).apply { proof = base.copy(capture = last) }
        rig.state = end.proof
        rig.now++
        val other = XTreeSource(rig.owner) { end }
        val b = other.read(last, true)!!
        assertSame(last, b.stamp.capture)
        assertSame(first.ticket, b.stamp.capture.ticket)
        assertTrue(b.tick > a.tick)
        assertNull(other.read(last, true))
        assertEquals(1, end.releases)
        assertThrows(UnsupportedOperationException::class.java) { (a.nodes as MutableList).clear() }
    }

    @Test fun independentProof() {
        for (bad in listOf(base.copy(window = 1), base.copy(version = 1), base.copy(epoch = 1),
            base.copy(field = Field()), base.copy(capture = last), base.copy(pkg = "other"),
            base.copy(foreground = false), base.copy(unlocked = false), base.copy(content = false))) {
            val rig = Rig()
            rig.root.proof = bad
            assertNull(rig.read())
            assertEquals(1, rig.root.releases)
            assertEquals(0, rig.root.getters.sum())
        }
        val rig = Rig()
        rig.root.onAttest = { rig.root.proof = base.copy(epoch = 7) }
        assertNull(rig.read())
    }

    @Test fun sensitivePreflight() {
        repeat(4) { kind ->
            val rig = Rig()
            val secret = H()
            secret.visible = kind != 0
            when (kind) {
                0 -> secret.password = true
                1 -> secret.password = null
                2 -> secret.sensitive = true
                3 -> secret.sensitive = null
            }
            rig.root.kids.add(secret)
            assertNull(rig.read())
            for (h in listOf(secret, rig.root)) {
                assertArrayEquals(IntArray(4), h.getters)
                assertEquals(1, h.releases)
            }
        }
    }

    @Test fun limits() {
        for (n in listOf(-1, 1023, 1024, Int.MAX_VALUE)) {
            val rig = Rig()
            rig.root.size = n
            if (n in 0..1024) repeat(n) { rig.root.kids.add(H()) }
            val result = rig.read()
            if (n == 1023) assertEquals(1024, result!!.nodes.size) else assertNull(result)
            assertEquals(if (n == 1023) 1023 else 0, rig.root.kids.sumOf { it!!.releases })
            assertEquals(1, rig.root.releases)
        }
        for (depth in 64..65) {
            val rig = Rig()
            var h = rig.root
            repeat(depth) { h = H().also { h.kids.add(it) } }
            assertEquals(depth == 64, rig.read() != null)
        }
    }

    @Test fun byteBudget() {
        val block = "💡".repeat(262143)
        for (suffix in listOf("猫", "猫x", "\ud800", "\udc00")) {
            val root = H(Node(text = block))
            root.kids.add(H(Node(hint = "a", description = suffix)))
            assertEquals(suffix == "猫", Rig(root).read() != null)
        }
    }

    @Test fun cleanup() {
        for (kind in 0..3) {
            val rig = Rig()
            val child = H()
            rig.root.kids.add(child)
            when (kind) {
                0 -> child.onRelease = { error("release") }
                1 -> child.onRelease = { throw InterruptedException() }
                2 -> child.onChild = { throw InterruptedException() }
                3 -> child.onRelease = { rig.owner.revoke() }
            }
            if (kind == 2) child.kids.add(null)
            assertNull(rig.read())
            assertEquals(kind in 1..2, Thread.interrupted())
            assertEquals(1, child.releases)
            assertEquals(1, rig.root.releases)
        }
    }

    @Test fun invalidate() {
        for (stage in 0..3) for (change in 0..4) {
            val rig = Rig()
            val child = H()
            rig.root.kids.add(child)
            fun invalidateNow() {
                when (change) {
                    0 -> rig.owner.revoke()
                    1 -> rig.state = null
                    2 -> rig.state = base.copy(version = 4)
                    3 -> rig.now = 10
                    4 -> rig.now = 0
                }
            }
            when (stage) {
                0 -> invalidateNow()
                1 -> rig.root.onChild = ::invalidateNow
                2, 3 -> {
                    rig.trigger = stage - 1
                    rig.root.onRelease = { rig.released = true }
                    rig.hook = ::invalidateNow
                }
            }
            assertNull("stage=$stage change=$change", rig.read())
            assertEquals(if (stage == 0) 0 else 1, rig.roots)
            assertEquals(rig.roots, child.releases)
            assertEquals(rig.roots, rig.root.releases)
        }
    }

    // Model only the second package check, pruning, missing edges and visible candidates.
    // No Android obtain copies. Counts cover root/child calls and release attempts.
    private fun legacy(rig: Rig): List<Node> {
        rig.roots++
        val window = H()
        try {
            if (window.proof.pkg != base.pkg) return emptyList()
        } finally { window.release(); rig.windowReleases += window.releases }
        rig.roots++
        val found = mutableListOf<Node>()
        fun visit(h: H, depth: Int) {
            try {
                if (depth > 20 || found.size >= 180 || !h.visible) return
                if (h.value != Node()) found.add(h.value)
                repeat(h.count) { h.child(it)?.let { child -> visit(child, depth + 1) } }
            } finally { h.release() }
        }
        if (rig.root.proof.pkg == base.pkg) visit(rig.root, 0)
        return found
    }

    @Test fun comparison() {
        val labels = listOf("Search results for cat", "「cat」の検索結果",
            "No results for cat", "「cat」の検索結果はありません。")
        for (old in listOf(true, false)) {
            var rejected = 0
            var unsafe = 0
            var roots = 0
            var calls = 0
            var releases = 0
            for (case in 0..13) {
                val all = mutableListOf<H>()
                fun handle(n: Node = Node()) = H(n).also { all.add(it) }
                val root = handle(heading(labels.getOrElse(case) { labels[0] }, case in 2..3))
                var rig = Rig(root)
                fun blocked() = handle(Node(resourceId = prefix + "login_button", text = "login"))
                when (case) {
                    4 -> repeat(850) { root.kids.add(handle()) }
                    5, 10 -> {
                        val parent = handle().apply { visible = false }
                        if (case == 5) {
                            val top = handle()
                            top.kids.add(parent)
                            parent.kids.add(root)
                            rig = Rig(top)
                        } else {
                            root.kids.add(parent)
                            parent.kids.add(blocked())
                        }
                    }
                    6 -> root.proof = base.copy(window = 55)
                    7 -> {
                        repeat(179) { root.kids.add(handle(Node(text = "item"))) }
                        root.kids.add(blocked())
                    }
                    8 -> {
                        var h = root
                        repeat(20) { h = handle().also { h.kids.add(it) } }
                        h.kids.add(blocked())
                    }
                    9 -> root.kids.add(null)
                    11 -> root.kids.add(root)
                    12 -> {
                        val h = handle()
                        root.kids.addAll(listOf(h, h))
                    }
                    13 -> {
                        root.kids.add(handle())
                        root.onChild = { rig.state = base.copy(version = 5) }
                    }
                }
                val nodes = if (old) legacy(rig) else rig.read()?.nodes.orEmpty()
                all.filter { !it.visible }.forEach { assertEquals(0, it.getters.sum()) }
                val outcome = XSearchEvidence.destination(nodes, "cat")
                if (case < 6) {
                    val expected = if (case in 2..3) XSearchEvidence.Destination.EMPTY else XSearchEvidence.Destination.RESULTS
                    if (outcome != expected) rejected++
                } else if (outcome != XSearchEvidence.Destination.UNCONFIRMED) unsafe++
                if (!old) assertTrue(all.all { it.releases <= 1 })
                roots += rig.roots
                calls += all.sumOf { it.calls }
                releases += all.sumOf { it.releases } + rig.windowReleases
            }
            println("legacy=$old rejected=$rejected unsafe=$unsafe roots=$roots children=$calls releases=$releases")
            assertEquals(if (old) 28 else 14, roots)
            assertEquals(if (old) 1078 else 1060, calls)
            assertEquals(if (old) 1105 else 1071, releases)
            assertEquals(if (old) 1 else 0, rejected)
            assertEquals(if (old) 8 else 0, unsafe)
        }
    }
}
