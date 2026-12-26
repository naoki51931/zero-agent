package com.zeroagent.app

import com.zeroagent.app.XReadAdapter.*
import com.zeroagent.app.XSearchEvidence.Destination.*
import com.zeroagent.app.XSearchEvidence.Node
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class XReadAdapterTest {
    private val id = "com.twitter.android:id/"
    private val ja = Node(id + "search_results_header", text = "検索結果：猫")
    private val en = ja.copy(text = "Search results for 猫")
    private val empty = Node(id + "search_results_empty", text = "No results for 猫")
    private val title = Node(id + "search_results_title", text = "「猫」の検索結果")
    private val none = Node(id + "search_empty_state", text = "No results matching 猫")
    private val base = Scope(1, 2, 3, 4, 5, 6, 7, Field(), "猫", 100, 110)

    private inner class Fake(val scope: Scope = base) : Owner, Source {
        override val grant = Grant(scope)
        var reads = 0
        var checks = 0
        var gate: (Int) -> Long? = { if (it < 2) 100L else 102L }
        var change: (Frame) -> Frame? = { it }
        override fun current(ticket: Ticket): Long? {
            check(ticket === grant.ticket)
            return gate(checks++)
        }
        override fun read(expected: Capture): Frame? {
            val tick = 100L + reads++
            return change(Frame(expected, scope, expected.field, tick, "com.twitter.android",
                true, true, Surface.CONTENT, true, true, true, listOf(ja)))
        }
        fun run() = XReadAdapter(this, this).compare(grant.ticket, true)
    }

    private fun normal(nodes: List<Node>, meaning: Meaning = Meaning.RESULTS, query: String = "猫") {
        val fake = Fake(base.copy(query = query))
        fake.change = { it.copy(nodes = nodes) }
        val old = if (meaning == Meaning.EMPTY) EMPTY else RESULTS
        assertEquals(nodes.toString(), Comparison(old, false, meaning), fake.run())
        assertEquals(2, fake.reads)
    }

    @Test fun thirteenStablePairs() {
        normal(listOf(ja))
        normal(listOf(en))
        normal(listOf(ja, en))
        normal(listOf(empty), Meaning.EMPTY)
        normal(listOf(ja.copy(resourceId = title.resourceId)))
        normal(listOf(en.copy(resourceId = id + "search_results_query")))
        normal(listOf(ja.copy(text = title.text)))
        normal(listOf(ja.copy(text = "検索結果: 猫")))
        normal(listOf(en.copy(text = "Search results matching 猫")))
        normal(listOf(empty.copy(resourceId = none.resourceId)), Meaning.EMPTY)
        normal(listOf(empty.copy(text = "「猫」の検索結果はありません。")), Meaning.EMPTY)
        normal(listOf(empty.copy(text = none.text)), Meaning.EMPTY)
        normal(listOf(title, Node(id + "login_button", visible = false)))
    }

    private fun reject(at: Int, transform: (Frame) -> Frame?) {
        val fake = Fake()
        fake.change = { if (fake.reads == at) transform(it) else it }
        assertNull(fake.run())
        assertEquals(at, fake.reads)
        assertNull(fake.run())
        assertEquals(at, fake.reads)
    }

    @Test fun fourteenUnsafeLabels() {
        val dog = ja.copy(text = "検索結果：犬")
        val ambiguous = listOf(listOf(ja.copy(description = "???")),
            listOf(ja.copy(resourceId = empty.resourceId)), listOf(title.copy(description = "?")),
            listOf(none.copy(text = title.text)))
        val refused = listOf(listOf(dog), listOf(ja, dog), listOf(ja, empty),
            listOf(ja.copy(visible = false)), listOf(ja.copy(resourceId = id + "post_body")),
            listOf(ja, Node(password = true)),
            listOf(ja, Node(id + "search_src_text", editable = true, focused = true)),
            listOf(ja.copy(editable = true)), listOf(ja.copy(resourceId = "other:id/search_results_header")),
            listOf(title, none))
        for (nodes in refused + ambiguous) {
            assertEquals(if (nodes in ambiguous) RESULTS else UNCONFIRMED, XSearchEvidence.destination(nodes, "猫"))
            reject(1) { it.copy(nodes = nodes) }
        }
    }

    @Test fun twentyBlockedPairs() {
        for (name in listOf("tweet_compose", "tweet_composer", "tweet_content", "dm_composer",
            "message_input", "login_password", "password", "login_button", "signup_button", "sign_in_button")) {
            val nodes = listOf(ja, Node(id + name))
            assertTrue(XSearchEvidence.isBlocked(nodes))
            assertEquals(UNCONFIRMED, XSearchEvidence.destination(nodes, "猫"))
            reject(1) { it.copy(nodes = nodes) }
            reject(2) { it.copy(nodes = nodes) }
        }
    }

    @Test fun twentySevenUntrustedFrames() {
        reject(2) { it.copy(field = Field()) }
        reject(2) { it.copy(field = Field(), nodes = listOf(en)) }
        reject(2) { it.copy(nodes = listOf(en)) }
        reject(2) { it.copy(pkg = "other") }
        reject(2) { it.copy(foreground = false) }
        reject(2) { it.copy(unlocked = false) }
        reject(2) { it.copy(surface = Surface.NOTIFICATION) }
        reject(2) { it.copy(surface = Surface.AUTH) }
        for (scope in listOf(base.copy(window = 9), base.copy(version = 9), base.copy(epoch = 9),
            base.copy(generation = 9), base.copy(job = 9), base.copy(request = 9), base.copy(query = "犬")))
            reject(2) { it.copy(scope = scope) }
        reject(2) { it.copy(capture = Capture(it.capture!!.ticket.copy(), base.field)) }
        for (at in 1..2) {
            reject(at) { it.copy(capture = null) }
            reject(at) { it.copy(completeSingleRoot = false) }
        }
        reject(2) { it.copy(capture = it.capture!!.copy()) }
        val fake = Fake()
        fake.change = { it.copy(capture = fake.grant.first) }
        assertNull(fake.run())
        for (time in listOf(110L, 99L, 100L)) reject(2) { it.copy(tick = time) }
        reject(2) { it.copy(live = false) }
        reject(2) { it.copy(consent = false) }
    }

    @Test fun stopAndConsentAtAllFourChecks() {
        for (at in 0..3) for (stop in listOf(true, false)) {
            val fake = Fake()
            fake.gate = {
                if (it == at && stop) fake.grant.revoke()
                if (it == at && !stop) null else if (it < 2) 100L else 102L
            }
            assertNull(fake.run())
            assertEquals(at.coerceAtMost(2), fake.reads)
            assertNull(fake.run())
        }
    }

    @Test fun exactQueries() {
        val q = "A  犬.*"
        for (label in listOf("検索結果： $q", "Search results for \"$q\"", "Search results matching “$q”"))
            normal(listOf(title.copy(text = label)), query = q)
        normal(listOf(none.copy(text = "「$q」の検索結果はありません")), Meaning.EMPTY, q)
        for (wrong in listOf("a  犬.*", "A 犬.*", "A  犬.*犬", "A  犬.* ", "A  犬.xyz")) {
            val fake = Fake(base.copy(query = q))
            fake.change = { it.copy(nodes = listOf(en.copy(text = "Search results for $wrong"))) }
            assertNull(fake.run())
        }
    }

    @Test fun offForgeryReplayAndMissingEvidence() {
        val fake = Fake()
        val adapter = XReadAdapter(fake, fake)
        val ticket = fake.grant.ticket
        assertNull(adapter.compare(ticket))
        assertNull(adapter.compare(ticket.copy(), true))
        assertNull(adapter.compare(Grant(base).ticket, true))
        assertEquals(0, fake.checks + fake.reads)
        assertNotNull(fake.run())
        assertNull(fake.run())
        assertEquals(2, fake.reads)
        reject(1) { null }
        reject(2) { it.copy(field = null) }
        reject(2) { it.copy(scope = base.copy(operation = 12)) }
        reject(1) { error("read") }
        for (scope in listOf(base.copy(job = 0), base.copy(operation = -1), base.copy(request = 0),
            base.copy(generation = 0), base.copy(query = " "))) assertNull(Fake(scope).run())
    }

    @Test fun abaAndStaleCapturesCannotRestoreGrant() {
        val fake = Fake()
        var version = base.version
        fun changeVersion(next: Long) {
            if (version != next) fake.grant.revoke()
            version = next
        }
        fake.change = {
            changeVersion(8)
            changeVersion(base.version)
            it.copy(scope = base.copy(version = version))
        }
        assertNull(fake.run())
        assertEquals(1, fake.reads)
        val next = Fake()
        next.change = { it.copy(capture = fake.grant.first) }
        assertNull(next.run())
        assertEquals(1, next.reads)
    }

    @Test fun finalOwnerFailureAndStopAfterDelivery() {
        val failed = Fake()
        val clock = failed.gate
        failed.gate = { if (it == 3) error("lost owner") else clock(it) }
        assertNull(failed.run())
        assertNull(failed.run())
        val delivered = Fake()
        val value = delivered.run()
        delivered.grant.revoke()
        assertEquals(Meaning.RESULTS, value?.strict)
        assertNull(delivered.run())
    }

    @Test fun finalClockAndInterrupt() {
        for (time in listOf(101L, 110L, null)) {
            val fake = Fake()
            val clock = fake.gate
            fake.gate = { if (it == 3) time else clock(it) }
            assertNull(fake.run())
        }
        val fake = Fake()
        fake.gate = { throw InterruptedException() }
        try {
            assertNull(fake.run())
        } finally {
            assertTrue(Thread.interrupted())
        }
    }

    @Test fun concurrentReplayAndStopBeforeDelivery() {
        val fake = Fake()
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val clock = fake.gate
        fake.gate = {
            if (it == 3) {
                reached.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
            }
            clock(it)
        }
        val result = java.util.concurrent.FutureTask<Comparison?> { fake.run() }
        val worker = thread { result.run() }
        assertTrue(reached.await(3, TimeUnit.SECONDS))
        assertNull(fake.run())
        fake.grant.revoke()
        resume.countDown()
        worker.join(3000)
        assertNull(result.get(1, TimeUnit.SECONDS))
        assertEquals(2, fake.reads)
    }
}
