package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class GesturePanelOwnerTest {
    private val panel = GesturePanelOwner()
    private var sameWindow = true
    private var running = true
    private var token = 1
    private val events = mutableListOf<String>()

    private fun hide(): (Boolean) -> Unit {
        val start = token
        return panel.begin(
            canRestore = { sameWindow },
            restore = { events.add("restore") },
            current = { acceptAutomaticResult(running, start, token) },
            notifyCancelled = { events.add("cancel message") }
        )
    }

    @Test fun completionAfterExhaustionRestoresOnce() {
        val finish = hide()
        panel.onDispatchResult(true, finish)
        assertEquals(emptyList<String>(), events)
        running = false
        finish(false)
        finish(true)
        assertEquals(listOf("restore"), events)
    }

    @Test fun cancellationAfterStopKeepsStopReason() {
        val finish = hide()
        running = false
        token++
        finish(true)
        assertEquals(listOf("restore"), events)
    }

    @Test fun oldCallbackCannotRevealNewSessionOrConsumeItsTicket() {
        val old = hide()
        panel.invalidate()
        token++
        val next = hide()
        old(true)
        assertEquals(emptyList<String>(), events)
        next(true)
        assertEquals(listOf("restore", "cancel message"), events)
    }

    @Test fun dismissalOrDestructionRevokesOwnership() {
        val finish = hide()
        panel.invalidate()
        finish(false)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun changedWindowCannotBeRevealedEvenByDuplicateCallback() {
        val finish = hide()
        sameWindow = false
        finish(true)
        sameWindow = true
        finish(false)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun rejectionRestoresWithoutWaitingForCallback() {
        val finish = hide()
        panel.onDispatchResult(false, finish)
        assertEquals(listOf("restore"), events)
        finish(true)
        assertEquals(listOf("restore"), events)
    }
}
