package com.zeroagent.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaArtGenerateGuardTest {
    private val button = SeaArtGenerateGuard.Evidence("A", "Generate", "500 600 650 650",
        "A", "Generate", "500 600 650 650", true, true)
    private val count = button.copy(source = "count", label = "x 1")
    private val cost = button.copy(source = "cost", label = "⚡ 32.4")

    @Test fun singleAndSharedOwner() {
        assertTrue(SeaArtGenerateGuard.allows(listOf(button), "A"))
        assertTrue(SeaArtGenerateGuard.allows(listOf(button, count), "A"))
        assertTrue(SeaArtGenerateGuard.allows(listOf(count, cost), null))
        assertTrue(SeaArtGenerateGuard.allows(listOf(count, cost).map { it.copy(clickable = false) }, null))
    }

    @Test fun rejectAmbiguityWithoutReselecting() {
        val other = button.copy(source = "B", owner = "B")
        assertFalse(SeaArtGenerateGuard.allows(listOf(button, other), "B"))
        assertFalse(SeaArtGenerateGuard.allows(listOf(count, cost.copy(owner = "B")), null))
        assertFalse(SeaArtGenerateGuard.allows(listOf(button.copy(usable = false)), "A"))
        assertFalse(SeaArtGenerateGuard.allows(listOf(button.copy(owner = null)), "A"))
    }

    @Test fun descriptionAloneDoesNotProveSemantics() {
        val help = button.copy(source = "help", label = "How to generate images")
        // Document the remaining ambiguity when the help text has a clickable owner.
        assertTrue(SeaArtGenerateGuard.allows(listOf(help), "A"))
    }

    @Test fun recheckEverySourceBeforeDispatch() {
        val before = listOf(count, cost)
        assertTrue(SeaArtGenerateGuard.unchanged(before) { id -> before.single { it.source == id } })
        for (changed in listOf(null, cost.copy(label = "Download"), cost.copy(usable = false),
            cost.copy(clickable = false), cost.copy(bounds = "moved"), cost.copy(owner = "B"), cost.copy(ownerLabel = "Share"),
            cost.copy(ownerBounds = "moved"))) {
            assertFalse(SeaArtGenerateGuard.unchanged(before) { if (it == count.source) count else changed })
        }
    }
}
