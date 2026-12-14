package com.zeroagent.app

import com.zeroagent.app.XSearchNavigation.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XSearchFocusTest {
    private val field = XSearchEvidence.Node("com.twitter.android:id/search_input", editable = true)
    private val ready = field.copy(focused = true)
    private val evidence = XSearchEvidence

    private fun prepare(vararg frames: List<XSearchEvidence.Node>, stop: Boolean = false): Outcome = runBlocking {
        var active = true
        var frame = 0
        XSearchNavigation.prepare({ active }, { evidence.inputScreen(frames[frame++]) },
            { error("No entry click") }, { error("No Back") }, { if (stop) active = false })
    }

    @Test fun unfocusedNeverAuthorizesInput() {
        val waiting = listOf(field)
        assertEquals(Outcome.EXHAUSTED, prepare(waiting, waiting, waiting, waiting))
        assertNull(evidence.focusedField(waiting))
    }

    @Test fun transitionRequiresObservedFocus() {
        assertEquals(Outcome.READY, prepare(listOf(field), listOf(field), listOf(ready)))
        assertEquals(1, evidence.focusedField(listOf(XSearchEvidence.Node(), ready)))
    }

    @Test fun lossBeforeWriteOrAmbiguityRevokesPermission() {
        assertEquals(Outcome.READY, prepare(listOf(ready)))
        assertNull(evidence.focusedField(listOf(field)))
        val ambiguous = listOf(ready, field)
        assertNull(evidence.focusedField(ambiguous))
        assertEquals(Outcome.BLOCKED, prepare(ambiguous))
    }

    @Test fun stopOrChangedScreenEndsWait() {
        assertEquals(Outcome.CANCELLED, prepare(listOf(field), stop = true))
        for (frame in listOf(emptyList(), listOf(XSearchEvidence.Node()), listOf(ready, field.copy(password = true)),
            listOf(ready.copy(visible = false)), listOf(ready.copy(enabled = false)))) {
            assertEquals(Outcome.BLOCKED, prepare(listOf(field), frame))
            assertNull(evidence.focusedField(frame))
        }
    }

    @Test fun correctRouteStillRequiresQueryAndResultProof() {
        val input = listOf(ready.copy(text = "猫"))
        assertEquals(Outcome.READY, prepare(input))
        assertEquals(0, evidence.focusedField(input))
        assertNull(evidence.confirmedInput(input, "犬"))
        assertEquals(0, evidence.confirmedInput(input, "猫"))
        assertEquals(XSearchEvidence.Destination.UNCONFIRMED, evidence.destination(input, "猫"))
        val results = listOf(XSearchEvidence.Node("com.twitter.android:id/search_results_header", text = "「猫」の検索結果"))
        assertEquals(XSearchEvidence.Destination.RESULTS, evidence.destination(results, "猫"))
    }
}
