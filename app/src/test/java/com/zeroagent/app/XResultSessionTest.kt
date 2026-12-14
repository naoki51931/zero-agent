package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Outcome
import com.zeroagent.app.XResultRecovery.Signal
import com.zeroagent.app.XSearchConfirmation.Screen
import com.zeroagent.app.XSearchConfirmation.Window
import com.zeroagent.app.XSearchEvidence.Node
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XResultSessionTest {
    private val query = "Go  囲碁"
    private val window = Window("com.twitter.android", 17)
    private fun ui(id: String, text: String = "") = Node("com.twitter.android:id/$id", text = text)
    private val field = ui("search_query", query).copy(editable = true, focused = true)
    private val button = ui("search_submit", "検索").copy(clickable = true)
    private val header = ui("search_results_header", "「$query」の検索結果")
    private val empty = ui("search_results_empty", "No results for $query")
    private var active = true

    private fun submit(extra: List<Node> = emptyList(), accepted: Boolean = true): XResultSession? {
        val gate = XSearchConfirmation(query)
        val nodes = listOf(field, button) + extra
        var clicks = 0
        var writes = 0
        var reads = 0
        runBlocking {
            gate.fillAndSubmit({ active }, { writes++; 0 }, {}, {}, {
                reads++
                Screen(window, window, nodes, nodes.indices.toList(), nodes.map { true })
            }, { assertEquals(1, it); clicks++; accepted })
        }
        assertEquals(1, writes)
        assertEquals(if (extra.isEmpty()) 2 else 1, reads)
        assertEquals(XSearchConfirmation.Outcome.STOPPED,
            gate.submit(0, { true }, { error("retry") }, { error("retry") }))
        assertEquals(if (extra.isEmpty()) 1 else 0, clicks)
        return gate.accepted
    }

    private fun session() = requireNotNull(submit()).also {
        assertEquals(window, it.window)
        assertEquals(query, it.query)
        it.event(window)
    }

    @Test fun acceptedClickStillNeedsStableExplicitResultOrEmpty() = runBlocking {
        for ((marker, outcome) in listOf(header to Outcome.RESULTS, empty to Outcome.EMPTY)) {
            val proof = session()
            var reads = 0
            assertEquals(outcome, XResultRecovery.observe({ active }, {}, {
                proof.observe(query, if (++reads == 1) emptyList() else listOf(marker))
            }))
            assertEquals(3, reads)
        }
    }

    @Test fun unknownOrStaleSubmissionHasNoSession() {
        assertNull(submit(accepted = false))
        assertNull(submit(listOf(header)))
        assertNull(submit(listOf(empty)))
        val proof = requireNotNull(submit())
        assertEquals(Signal.BLOCKED, proof.observe(query, listOf(header)))
        proof.event(window)
        assertEquals(Signal.BLOCKED, proof.observe(query, listOf(header)))
    }

    @Test fun missingHeadingNeverCollects() = runBlocking {
        val proof = session()
        var reads = 0
        assertEquals(Outcome.TIMED_OUT, XResultRecovery.observe({ active }, {}, {
            reads++
            proof.observe(query, listOf(ui("tab", "Latest"), ui("list"), Node(text = query)))
        }))
        assertEquals(8, reads)
    }

    @Test fun disappearingOrContradictoryProofCannotBeRevived() {
        for (gap in listOf(null, emptyList(), listOf(empty), listOf(field),
            listOf(header.copy(text = "検索結果：Go 囲碁")), listOf(ui("rate_limit")),
            listOf(Node(password = true)), listOf(ui("login_button")))) {
            val proof = session()
            assertEquals(Signal.PENDING, proof.observe(query, listOf(header)))
            assertEquals(Signal.BLOCKED, proof.observe(query, gap))
            repeat(2) { assertEquals(Signal.BLOCKED, proof.observe(query, listOf(header))) }
        }
    }

    @Test fun leavingAndReturningToOriginalWindowInvalidatesEvenVerifiedResults() {
        for (other in listOf(window.copy(id = 18), window.copy(owner = "other"))) {
            val proof = session()
            proof.observe(query, listOf(header))
            assertEquals(Signal.RESULTS, proof.observe(query, listOf(header)))
            proof.event(other)
            proof.event(window)
            assertEquals(Signal.WRONG_WINDOW, proof.observe(query, listOf(header)))
        }
    }

    @Test fun wrongRequestAndCancellationInvalidateProof() {
        assertEquals(Signal.BLOCKED, session().observe("other", listOf(header)))
        val proof = session()
        proof.observe(query, listOf(header))
        active = false
        assertEquals(Signal.BLOCKED, proof.observe(query, listOf(header)))
    }
}
