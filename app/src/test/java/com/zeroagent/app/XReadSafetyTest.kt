package com.zeroagent.app

import com.zeroagent.app.XReadAdapter.*
import com.zeroagent.app.XSearchEvidence.Node
import org.junit.Assert.*
import org.junit.Test

class XReadSafetyTest {
    private val scope = Scope(1, 2, 3, 4, 5, 6, 7, Field(), "猫", 100, 110)
    private val header = Node("com.twitter.android:id/search_results_header", text = "検索結果：猫")
    private val title = header.copy(resourceId = "com.twitter.android:id/search_results_title")
    private val body = Node(text = "a")
    private inner class Probe(val request: Scope = scope) : Owner, Source {
        var active = Grant(request)
        var refs = 0
        var checks = 0
        var reads = 0
        var swap = -1
        var nodes: (Int) -> List<Node> = { listOf(header) }
        override val grant: Grant get() { refs++; return active }
        override fun current(ticket: Ticket): Long {
            if (checks++ == swap) active = Grant(request)
            return if (checks <= 2) 100 else 102
        }
        override fun read(expected: Capture): Frame {
            reads++
            return Frame(expected, request, request.field, 99L + reads, "com.twitter.android",
                true, true, Surface.CONTENT, true, true, true, nodes(reads))
        }
        val adapter = XReadAdapter(this, this)
        fun run() = adapter.compare(active.ticket, true)
    }

    @Test fun onlyCompareCanRead() {
        val p = Probe()
        assertNull(p.adapter.compare(p.active.ticket))
        assertEquals(0, p.refs + p.checks + p.reads)
        val api = XReadAdapter::class.java.declaredMethods.filter {
            java.lang.reflect.Modifier.isPublic(it.modifiers) && !it.isSynthetic
        }
        assertEquals(listOf("compare"), api.map { it.name })
        for (type in listOf(Grant::class.java, Owner::class.java)) {
            for (method in type.declaredMethods) {
                assertTrue(method.parameterTypes.all { it == Ticket::class.java })
                assertNotEquals(Comparison::class.java, method.returnType)
            }
        }
        p.nodes = { error("source") }
        assertNull(p.run())
        assertEquals(1, p.reads)
    }

    @Test fun ownerReplacementWithoutRevocation() {
        for (at in 0..3) {
            val p = Probe()
            p.swap = at
            assertNull(p.run())
            assertEquals(at.coerceAtMost(2), p.reads)
        }
        val p = Probe()
        p.nodes = { p.active = Grant(scope); listOf(header) }
        assertNull(p.run())
        assertEquals(1, p.reads)
    }

    @Test fun sameHeadingsWithIndependentScreenProof() {
        for (other in listOf(listOf(body, title, header), listOf(header, title),
            listOf(header, title, body.copy(text = "b")))) {
            val p = Probe()
            p.nodes = { if (it == 1) listOf(header, title, body) else other }
            assertEquals(Meaning.RESULTS, p.run()?.strict)
            assertEquals(2, p.reads)
        }
        for (other in listOf(listOf(header), listOf(header, title.copy(description = "?")),
            listOf(title, header, Node("com.twitter.android:id/login_button")))) {
            val p = Probe()
            p.nodes = { if (it == 1) listOf(header, title) else other }
            assertNull(p.run())
            assertEquals(2, p.reads)
        }
    }

    private fun pair(nodes: List<Node>, accepted: Boolean) {
        val p = Probe()
        p.nodes = { nodes }
        assertEquals(accepted, p.run() != null)
        assertEquals(if (accepted) 2 else 1, p.reads)
    }

    @Test fun boundedBeforeBulkCopy() {
        pair(listOf(header) + List(1023) { body }, true)
        pair(listOf(header) + List(1024) { body }, false)
        pair(object : AbstractList<Node>() {
            override val size = Int.MAX_VALUE
            override fun get(index: Int): Node = throw AssertionError("unbounded access")
        }, false)
        val room = 1048576 - (header.resourceId + header.text).toByteArray().size
        val bytes = "😀".repeat(room / 4) + "a".repeat(room % 4)
        pair(listOf(header, Node(hint = bytes)), true)
        pair(listOf(header, Node(hint = bytes, description = "a")), false)
        pair(listOf(header, Node(text = "\uD800")), false)
        val over = Probe()
        over.nodes = { if (it == 1) listOf(header) else listOf(header, Node(hint = bytes + "a")) }
        assertNull(over.run())
        assertEquals(2, over.reads)
        for (n in listOf(1024, 1025)) {
            val q = "😀".repeat(n)
            val p = Probe(scope.copy(query = q))
            p.nodes = { listOf(header.copy(text = "検索結果：$q")) }
            assertEquals(n == 1024, p.run() != null)
            assertEquals(if (n == 1024) 2 else 0, p.reads)
        }
    }

    @Test fun contaminationAndListCallbacks() {
        pair(listOf(header, Node(password = true, visible = false, text = "fixture")), false)
        for (mode in 0..2) {
            val p = Probe()
            var calls = 0
            p.nodes = {
                object : AbstractList<Node>() {
                    override val size = 1
                    override fun get(index: Int): Node {
                        calls++
                        when (mode) {
                            0 -> if (calls > 1) return body
                            1 -> p.active.revoke()
                            2 -> error("list")
                        }
                        return header
                    }
                }
            }
            assertNull(p.run())
            assertEquals(1, p.reads)
        }
        for (reported in listOf(1, 3)) {
            pair(object : AbstractList<Node>() {
                override val size = reported
                override fun get(index: Int) = header
                override fun iterator() = listOf(header, header).iterator()
            }, false)
        }
        val values = mutableListOf(header)
        val p = Probe()
        p.nodes = {
            if (it == 2) values[0] = title
            values
        }
        assertNull(p.run())
        assertEquals(2, p.reads)
    }
}
