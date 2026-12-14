package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Destination
import com.zeroagent.app.XSearchEvidence.Node
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XResultProofTest {
    private val query = "A  b"
    private fun ui(id: String, text: String = "") = Node(resourceId = "com.twitter.android:id/$id", text = text)
    private val header = ui("search_results_header", "Search results for $query")
    private val input = ui("search_query", query).copy(editable = true, focused = true)
    private fun check(expected: Destination, vararg nodes: Node) =
        assertEquals(expected, XSearchEvidence.destination(nodes.toList(), query))

    @Test fun exactResultsAndExplicitEmptyAreSeparate() {
        check(Destination.RESULTS, header)
        check(Destination.UNCONFIRMED, header.copy(text = header.text + " "))
        check(Destination.UNCONFIRMED, header.copy(text = "Search results for  $query"))
        check(Destination.EMPTY, ui("search_results_empty", "No results for $query"))
        check(Destination.UNCONFIRMED, ui("search_results_empty", header.text))
        check(Destination.UNCONFIRMED, header.copy(text = "Search results for A b"))
        check(Destination.UNCONFIRMED, header.copy(text = "Search results for a  b"))
        check(Destination.UNCONFIRMED, header, ui("search_results_query", "old"))
    }

    @Test fun unrelatedSignalsNeverReplaceMissingProof() {
        val weak = listOf(Node(text = header.text), ui("tweet_text", query), ui("tab", "Latest"),
            ui("list"), ui("search_results_query", query), header.copy(visible = false),
            Node(resourceId = "foreign:id/search_results_header", description = header.text))
        weak.forEach { check(Destination.UNCONFIRMED, it) }
        check(Destination.UNCONFIRMED, *weak.toTypedArray())
    }

    @Test fun staleSurfacePreventsSubmissionEvenBehindFocusedInput() {
        assertEquals(0, XSearchEvidence.cleanInput(listOf(input), query))
        for (extra in listOf(header, ui("search_results_title", "old"), ui("search_empty_state"),
                ui("captcha"), ui("rate_limit"), Node(password = true), Node(description = "ログイン"))) {
            assertNull(XSearchEvidence.cleanInput(listOf(input, extra), query))
        }
        check(Destination.UNCONFIRMED, header, input.copy(focused = false))
        check(Destination.UNCONFIRMED, header, ui("account_locked"))
        check(Destination.UNCONFIRMED, header, Node(text = "Rate limit exceeded"))
    }

    @Test fun onlyKnownSameWindowAndExactPackageAreAccepted() {
        assertTrue(XResultScan.owns(7, 7, "com.twitter.android"))
        assertFalse(XResultScan.owns(7, 8, "com.twitter.android"))
        assertFalse(XResultScan.owns(-1, -1, "com.twitter.android"))
        assertFalse(XResultScan.owns(7, 7, "com.twitter.android.fake"))
        assertFalse(XResultScan.owns(7, 7, null))
    }

    @Test fun incompleteTreeCannotAuthorizeEvenAfterSeeingHeader() {
        val released = mutableListOf<Node>()
        fun scan(last: Node?) = XResultScan.complete(Node(), { !it.password },
            { if (it.resourceId.isEmpty()) 2 else 0 },
            { _, i -> if (i == 0) header else last }, { released.add(it) })
        assertFalse(scan(null))
        assertEquals(listOf(header), released)
        assertFalse(scan(header.copy(password = true)))
        assertTrue(scan(ui("list")))
        assertFalse(XResultScan.complete(0, { true }, { 1 }, { n, _ -> n + 1 }, {}))
        assertFalse(XResultScan.complete(0, { true }, { 512 }, { _, _ -> 1 }, {}))
    }

    @Test fun cancellationInsideObservationWinsOverSuccess() = runBlocking {
        var active = true
        assertEquals(XResultRecovery.Outcome.CANCELLED, XResultRecovery.observe({ active }, {}, {
            active = false
            XResultRecovery.Signal.RESULTS
        }))
    }
}
