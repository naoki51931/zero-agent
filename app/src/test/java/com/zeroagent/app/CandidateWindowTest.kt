package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class CandidateWindowTest {
    private val screen = CandidateWindow("browser", 7, "page")
    private var calls = 0

    private fun attempt(ticket: CandidateTicket, current: CandidateWindow? = screen,
                        node: CandidateWindow? = screen, now: Long = 101) =
        ticket.execute(node?.pkg, node?.id, { current }, { now }) { calls++; true }

    @Test fun panelCallAndAppSwitchCannotReplayAfterReturn() {
        for (other in listOf("system", "dialer", "other", "browser")) {
            val ticket = CandidateTicket(screen, 100)
            assertFalse(attempt(ticket, screen.copy(pkg = other, id = 8)))
            assertFalse(attempt(ticket))
        }
        assertEquals(0, calls)
    }

    @Test fun interveningWindowEventInvalidatesEvenBeforeProposalArrives() {
        val ticket = CandidateTicket(screen, 100)
        ticket.onEvent(windowChanged = true)
        assertFalse(attempt(ticket))
        assertEquals(0, calls)
    }

    @Test fun notificationRequiresPositiveRecheckAndIsSingleUse() {
        for (current in listOf(null, screen.copy(pkg = "another"), screen.copy(page = "changed"), screen)) {
            val ticket = CandidateTicket(screen, 100)
            ticket.onEvent(windowChanged = false)
            assertEquals(current == screen, attempt(ticket, current))
            assertFalse(attempt(ticket))
        }
        assertEquals(1, calls)
    }

    @Test fun unknownOrMismatchedSourceAndExpiredObservationsFailClosed() {
        for (node in listOf(null, screen.copy(id = 9), screen.copy(pkg = "other"))) {
            assertFalse(attempt(CandidateTicket(screen, 100), node = node))
        }
        for (origin in listOf(null, screen.copy(id = -1), screen.copy(pkg = ""), screen.copy(page = ""))) {
            assertFalse(attempt(CandidateTicket(origin, 100), origin, origin))
        }
        for (now in listOf(99L, 30101L)) assertFalse(attempt(CandidateTicket(screen, 100), now = now))
        assertEquals(0, calls)
    }
}
