package com.zeroagent.app

import com.zeroagent.app.XSearchConfirmation.Outcome
import com.zeroagent.app.XSearchConfirmation.Screen
import com.zeroagent.app.XSearchConfirmation.Window
import com.zeroagent.app.XSearchEvidence.Node
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class XSearchIntegrationTest {
    private val query = "Go  囲碁"
    private val prefix = "com.twitter.android:id/"
    private val window = Window("com.twitter.android", 7)
    private val field = Node(prefix + "search_query", editable = true, focused = true)
    private val typed = field.copy(text = query)
    private val button = Node(prefix + "search_submit", text = "検索", clickable = true)
    private fun screen(vararg nodes: Node) =
        Screen(window, window, nodes.toList(), nodes.indices.toList(), nodes.map { true })
    private val ready = screen(typed, button)
    private var writes = 0
    private var clicks = 0
    private var reads = 0
    private var releases = 0

    private fun runSearch(
        last: Screen<Int>? = ready, cancel: Boolean = false, accepted: Boolean = true,
        beforeInput: Node = field
    ) = runBlocking {
        var active = true
        var focused = false
        val initialReads = reads
        val prepared = XSearchNavigation.prepare({ active },
            { XSearchEvidence.inputScreen(listOf(field.copy(focused = focused))) },
            { error("unexpected entry click") }, { error("unexpected back") },
            { assertEquals(300L, it); focused = true })
        assertEquals(XSearchNavigation.Outcome.READY, prepared)
        XSearchConfirmation(query).fillAndSubmit(
            active = { active },
            fill = { XSearchEvidence.focusedField(listOf(beforeInput))?.also { writes++ } },
            afterInput = { if (cancel) active = false },
            release = { assertEquals(0, it); releases++ },
            observe = { if (++reads == initialReads + 1) ready else last },
            click = { assertEquals(1, it); clicks++; accepted }
        )
    }

    @Test fun delayedFocusThenOneClickAndIndependentResultProof() {
        assertEquals(Outcome.ACCEPTED, runSearch())
        assertEquals(listOf(1, 2, 1, 1), listOf(writes, reads, clicks, releases))
        assertEquals(XSearchEvidence.Destination.UNCONFIRMED, XSearchEvidence.destination(ready.nodes, query))
        val header = Node(prefix + "search_results_header", text = "検索結果：$query")
        assertEquals(XSearchEvidence.Destination.RESULTS, XSearchEvidence.destination(listOf(header), query))
    }

    @Test fun lostFocusBeforeWriteStopsWithoutRetry() {
        assertEquals(null, runSearch(beforeInput = field.copy(focused = false)))
        assertEquals(listOf(0, 0, 0, 0), listOf(writes, reads, clicks, releases))
    }

    @Test fun changedOrAmbiguousScreenNeverDispatches() {
        val other = window.copy(id = 8)
        val changes = listOf(null, ready.copy(window = other, event = other), ready.copy(event = other),
            ready.copy(identities = listOf(4, 1)), screen(typed.copy(focused = false), button),
            screen(typed.copy(enabled = false), button), screen(typed.copy(text = "Go 囲碁"), button),
            screen(typed, button, button), screen(typed, typed, button))
        changes.forEach { assertEquals(it.toString(), Outcome.STOPPED, runSearch(last = it)) }
        assertEquals(listOf(changes.size, 0, changes.size), listOf(writes, clicks, releases))
    }

    @Test fun cancelDuringInputWaitReleasesWithoutFurtherObservation() {
        assertEquals(Outcome.STOPPED, runSearch(cancel = true))
        assertEquals(listOf(1, 0, 0, 1), listOf(writes, reads, clicks, releases))
    }

    @Test fun unknownClickStopsAfterOneDispatch() {
        assertEquals(Outcome.UNKNOWN, runSearch(accepted = false))
        assertEquals(listOf(1, 2, 1, 1), listOf(writes, reads, clicks, releases))
    }
}
