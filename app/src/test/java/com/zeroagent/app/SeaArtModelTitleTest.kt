package com.zeroagent.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaArtModelTitleTest {
    private val target = "GR-Illustrious 3in1"

    // Synthetic screen contract only. Each card owns its complete title fields.
    private data class Card(val title: String, val edition: String? = null, val badge: String = "")

    private fun matches(vararg cards: Card) = SeaArtModelTitle.unique(target, cards.map {
        if (it.edition == null) it.title else "${it.title} ${it.edition}"
    })

    @Test fun orderedTitleAndEdition() {
        assertTrue(matches(Card("Other"), Card("GR_Illustrious", "3IN1")))
    }

    @Test fun singleLabel() {
        assertTrue(matches(Card(target)))
        assertTrue(matches(Card(" gr_ILLUSTRIOUS  3in1 ")))
    }

    @Test fun separateCardsOrBadgeCannotCompleteTitle() {
        assertFalse(matches(Card("GR-Illustrious"), Card("3in1")))
        assertFalse(matches(Card("GR-Illustrious", badge = "3in1")))
        assertFalse(matches(Card("3in1", "GR-Illustrious")))
    }

    @Test fun duplicateCandidatesRemainAmbiguous() {
        assertFalse(matches(Card(target), Card(target)))
        assertFalse(matches(Card(target), Card("GR-Illustrious", "3in1")))
    }

    @Test fun noSubstringOrAlias() {
        for (name in listOf("GR-Illustrious", "GR-Illustrious 3in10", "Fake $target", "$target XL", "GRI 3in1")) {
            assertFalse(matches(Card(name)))
        }
        assertFalse(matches(Card(target, "Pro")))
        assertFalse(SeaArtModelTitle.unique("_-", listOf("-")))
    }

    @Test fun textAndDescriptionAreNotFragments() {
        assertTrue(matches(Card(SeaArtModelTitle.singleLabel(target, target))))
        assertTrue(matches(Card(SeaArtModelTitle.singleLabel(null, target))))
        assertFalse(matches(Card(SeaArtModelTitle.singleLabel("GR-Illustrious", "3in1"))))
        assertFalse(matches(Card(SeaArtModelTitle.singleLabel(target, "Other"))))
    }

    @Test fun previousFalsePositivesMustStopBeforeSelectorFallback() {
        for (labels in listOf(listOf("GR-Illustrious", "3in1"), listOf("$target XL"), listOf(target, target))) {
            assertFalse(SeaArtModelTitle.unique(target, labels))
            assertTrue(SeaArtModelTitle.wouldHaveAdvanced(target, labels))
        }
        assertFalse(SeaArtModelTitle.wouldHaveAdvanced(target, listOf("Other")))
    }
}
