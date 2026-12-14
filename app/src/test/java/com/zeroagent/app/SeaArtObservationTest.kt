package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtObservationTest {
    private val policy = SeaArtObservation
    private val start = 500L
    private var clock = start
    private val old = SeaArtGenerationEvidence.Asset("old", "old.png")
    private val fresh = SeaArtGenerationEvidence.Asset("new", "new.png")
    private val grid = SeaArtGenerationEvidence.Grid("results", true, listOf(old))
    private val before = requireNotNull(SeaArtGenerationEvidence.baseline(grid))

    // The fixture knows the job, but the visible screen exposes only a generic busy flag.
    private data class Screen(val job: String, val busy: Boolean, val login: Boolean = false,
                              val editor: Boolean = true)

    private fun observe(screen: Screen, reads: Int, active: Boolean = true) =
        policy.endReason(active, start, clock, reads, screen.editor, screen.login)

    @Test fun sameJobStillRunningAtLegacyTimeout() {
        val accepted = Screen("A", true)
        clock += 899_999
        assertNull(observe(accepted, 598))
        clock++
        assertNotNull(observe(accepted, 599))
        clock++
        // Old flow and service both tested this before inspecting the screen.
        assertTrue(clock - start > 15 * 60_000L && accepted.busy)
        assertNotNull(observe(accepted, 600))
        assertEquals(observe(accepted, 600), observe(Screen("B", true), 600))
        assertEquals(SeaArtGenerationEvidence.Status.UNKNOWN, SeaArtGenerationEvidence.evaluate(
            before, "results", grid.copy(assets = listOf(old, fresh)), true, false, false,
            observe(accepted, 600) != null, emptySet()).status)
    }

    @Test fun frozenClockAndInterruptions() {
        val screen = Screen("A", true)
        repeat(1200) { assertNull(observe(screen, it)) }
        assertNotNull(observe(screen, 1200))
        assertNotNull(observe(screen, 1, false))
        assertNotNull(observe(screen.copy(login = true), 1))
        assertNotNull(observe(screen.copy(editor = false), 1))
        clock--
        assertNotNull(observe(screen, 1))
    }

    @Test fun onlyFreshUnrequestedResultsAfterBusy() {
        fun candidates(busy: Boolean, requested: Set<String>, vararg assets: SeaArtGenerationEvidence.Asset) =
            SeaArtGenerationEvidence.evaluate(before, "results", grid.copy(assets = assets.toList()),
                true, busy, false, false, requested).assets
        assertTrue(candidates(true, emptySet(), old, fresh).isEmpty())
        assertTrue(candidates(false, emptySet(), old).isEmpty())
        assertTrue(candidates(false, emptySet(), fresh).isEmpty())
        assertTrue(candidates(false, setOf("new"), old, fresh).isEmpty())
        assertEquals(listOf(fresh), candidates(false, emptySet(), old, fresh))
    }
}
