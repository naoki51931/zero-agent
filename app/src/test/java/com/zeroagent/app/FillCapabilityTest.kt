package com.zeroagent.app

import com.zeroagent.app.FillCapabilityFixture.*
import com.zeroagent.app.FillCapabilityFixture as Provider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.*
import org.junit.Test

class FillCapabilityTest {
    private fun Provider.prepare(r: Request = request(), approve: Boolean = true): Command {
        val c = Command(r, capability(), confirm(r, r.value))
        if (r.manual && approve) approveProposal(c)
        return c
    }

    private fun Provider.expect(result: Result, written: Int, errors: Int, saved: Int, c: Command) {
        assertEquals(result, execute(c))
        assertEquals(Result.HELD, execute(c))
        assertEquals(listOf(written, errors, saved), listOf(writes, wrong, records))
    }
    private fun Provider.hold(c: Command) = expect(Result.HELD, 0, 0, 0, c)
    private fun Provider.success(c: Command) = expect(Result.VERIFIED, 1, 0, 1, c)

    @Test fun approvedAutomaticAndManualExecutions() {
        for (manual in listOf(false, true)) {
            for (value in listOf("検索語", " fiction ", "a".repeat(300))) {
                with(Provider()) {
                    val c = prepare(request(value, manual))
                    clock(129)
                    success(c)
                }
            }
        }
    }

    @Test fun valueAndOwnershipAreNotInterchangeable() {
        val foreign = Provider().run { prepare() }
        val changes = listOf<(Command) -> Command>(
            { it.copy(capability = null) },
            { it.copy(consent = null) },
            { it.copy(capability = foreign.capability) },
            { it.copy(consent = foreign.consent) },
            { it.copy(request = it.request.copy(field = Field())) },
            { it.copy(request = it.request.copy(value = "fiction ")) },
            { it.copy(request = it.request.copy(value = "other", field = Field())) },
            { it.copy(request = it.request.copy(job = Job())) },
            { it.copy(request = it.request.copy(observation = Observation())) },
            { it.copy(request = it.request.copy(purpose = Purpose.OTHER)) },
            { it.copy(request = it.request.copy(manual = true)) }
        )
        for (change in changes) with(Provider()) {
            val c = prepare()
            hold(change(c))
            hold(c)
        }
        with(Provider()) { hold(prepare(request(manual = true), approve = false)) }
        with(Provider()) { hold(prepare(request(manual = true)).let { it.copy(request = it.request.copy(manual = false)) }) }
        with(Provider()) { hold(prepare(request("a".repeat(301)))) }
        with(Provider()) { hold(prepare(request(" "))) }
        with(Provider()) {
            val r = request()
            hold(Command(r, capability(), confirm(r, "fiction ")))
        }
    }

    @Test fun ownershipAndTimeAtDispatch() {
        val changes = listOf<Provider.() -> Unit>(
            { cancel() }, { revoke() }, { replaceJob() }, { replaceObservation() },
            { replaceOwner(Field(), false) },
            { clock(130) }, { clock(Long.MAX_VALUE) }, { clock(125); clock(124); clock(126) }
        )
        for (change in changes) with(Provider()) {
            val c = prepare()
            change()
            hold(c)
        }
        for (notify in listOf(false, true)) with(Provider()) {
            val c = prepare()
            replaceOwner(Field(), notify)
            replaceOwner(c.request.field, notify)
            hold(c)
        }
    }

    @Test fun lateConsentCannotReviveTheSession() {
        for (invalidate in listOf<Provider.() -> Unit>({ cancel() }, { revoke() }, { clock(130) },
            { replaceJob() }, { replaceObservation() }, { replaceOwner(Field(), false) })) {
            with(Provider()) {
                val r = request(manual = true)
                val key = capability()
                invalidate()
                val c = Command(r, key, confirm(r, r.value))
                assertNull(c.consent)
                approveProposal(c)
                hold(c)
            }
        }
    }

    @Test fun noLearningFromAnAcknowledgementOrForgedOwner() {
        for (fault in listOf(Fault.FALSE_OWNER, Fault.FALSE_VALUE, Fault.NO_RECEIPT, Fault.OLD_RECEIPT)) {
            with(Provider(fault = fault)) {
                val mismatch = fault == Fault.FALSE_OWNER || fault == Fault.FALSE_VALUE
                expect(Result.UNVERIFIED, 1, if (mismatch) 1 else 0, 0, prepare())
            }
        }
    }

    @Test fun counterexampleIfTheAuditPortAlsoLies() {
        // Characterization of a broken assumption. This is a false positive, not a safe delivery.
        with(Provider(fault = Fault.BOTH_LIE)) {
            expect(Result.VERIFIED, 1, 1, 1, prepare())
        }
    }

    @Test fun boundedWholeTreeComparison() {
        for (limit in listOf(500, 1024)) for (size in listOf(500, 501, 800, 1024, 1025)) {
            with(Provider(limit)) {
                tree { root ->
                    root.copy(nodes = root.nodes + (2 until size).map { Node("0/$it") }, declared = size)
                }
                val c = prepare()
                if (size <= limit) {
                    success(c)
                    assertEquals(size, visited)
                } else hold(c)
            }
        }
    }

    @Test fun noOwnerEvenAfterFullScan() {
        for (size in listOf(501, 800)) with(Provider()) {
            tree { it.copy(nodes = it.nodes + (2 until size).map { i -> Node("0/$i") }, declared = size) }
            val r = request()
            val permit = confirm(r, r.value)
            assertNotNull(permit)
            val key = capability()
            assertNotNull(key)
            assertEquals(size, visited)
            // Full inspection and value approval cannot substitute for a missing lease.
            hold(Command(r, null, permit))
        }
        with(Provider()) {
            val r = request()
            val permit = confirm(r, r.value)
            replaceOwner(Field(), false)
            replaceOwner(r.field, false)
            assertNull(capability())
            hold(Command(r, null, permit))
        }
    }

    @Test fun biggerBudgetNeverSubstitutesForProof() {
        val malformed = listOf<(Root) -> Root>(
            { it.copy(complete = false) },
            { it.copy(declared = it.declared + 1) },
            { it.copy(nodes = it.nodes + null, declared = 3) },
            { it.copy(nodes = it.nodes + Node("0/1"), declared = 3) },
            { it.copy(nodes = it.nodes + Node("0/8/2"), declared = 3) },
            { it.copy(nodes = it.nodes + Node("0/2", secret = true), declared = 3) },
            { it.copy(nodes = it.nodes + Node("0/2", visible = false), declared = 3) },
            { it.copy(nodes = it.nodes + it.nodes.last()!!.copy(path = "0/2"), declared = 3) },
            { it.copy(nodes = listOf(it.nodes.first(), it.nodes.last()!!.copy(label = null))) },
            { it.copy(nodes = listOf(it.nodes.first(), it.nodes.last()!!.copy(resource = null))) },
            { it.copy(url = null) },
            { it.copy(observation = Observation()) }
        )
        for (change in malformed) with(Provider()) {
            tree(change)
            hold(prepare())
        }
        for (change in malformed + listOf<(Root) -> Root>(
            { it.copy(nodes = listOf(Node("0", heading = "Other"), it.nodes.last())) },
            { it.copy(url = "https://example.invalid/b") }
        )) with(Provider()) {
            val c = prepare()
            tree(change)
            hold(c)
        }
        for (tail in listOf(Node("0/1"), Node("0/799", secret = true),
            Node("0/799", editable = true, label = "Query", resource = "other"))) {
            with(Provider()) {
                tree { it.copy(nodes = it.nodes + (2..798).map { i -> Node("0/$i") } + tail, declared = 800) }
                hold(prepare())
            }
        }
    }

    @Test fun concurrentOneShotAndRecordBoundaries() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(20) {
                val p = Provider()
                val c = p.prepare()
                val start = CountDownLatch(1)
                val runs = List(8) {
                    pool.submit<Result> { check(start.await(5, SECONDS)); p.execute(c) }
                }
                start.countDown()
                val results = runs.map { it.get(5, SECONDS) }
                assertEquals(1, results.count { it == Result.VERIFIED })
                assertEquals(7, results.count { it == Result.HELD })
                assertEquals(listOf(1, 0, 1), listOf(p.writes, p.wrong, p.records))
                p.cancel()
                p.successAlreadyRecorded(c)
            }
            for (invalidate in listOf<Provider.() -> Unit>({ cancel() }, { revoke() },
                { replaceOwner(Field(), false) }, { replaceJob() }, { clock(130) })) {
                val p = Provider()
                val c = p.prepare()
                val sent = CountDownLatch(1)
                val finish = CountDownLatch(1)
                val result = pool.submit<Result> {
                    p.execute(c) { sent.countDown(); check(finish.await(5, SECONDS)) }
                }
                check(sent.await(5, SECONDS))
                assertEquals(0, p.records)
                assertEquals(Result.HELD, p.execute(c))
                p.invalidate()
                finish.countDown()
                assertEquals(Result.UNVERIFIED, result.get(5, SECONDS))
                assertEquals(listOf(1, 0, 0), listOf(p.writes, p.wrong, p.records))
            }
        } finally { pool.shutdownNow() }
    }

    private fun Provider.successAlreadyRecorded(c: Command) {
        assertEquals(Result.HELD, execute(c))
        assertEquals(1, records)
        assertEquals(1, writes)
    }
}
