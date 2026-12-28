package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtPromptEvidenceTest {
    @Test fun rejectsSharedPrefixDifferentTailAndTruncation() {
        val common = "a".repeat(80)
        assertFalse(SeaArtPromptEvidence.matches(common + "original", common + "changed ending"))
        assertFalse(SeaArtPromptEvidence.matches(common + "original", common.take(60) + "…"))
    }

    @Test fun completeMultilinePromptOnly() {
        assertTrue(SeaArtPromptEvidence.matches("line 1\nline 2", "line 1\r\nline 2"))
        assertFalse(SeaArtPromptEvidence.matches("line 1\nline 2", "line 1 line 2"))
        assertFalse(SeaArtPromptEvidence.matches("prompt", null))
        assertFalse(SeaArtPromptEvidence.matches(" ", " "))
    }

    @Test fun selectsOnlyOneExplicitComposerField() {
        val evidence = SeaArtPromptEvidence
        assertEquals(1, evidence.uniqueComposer(listOf("Search", "プロンプト", "LoRA")))
        assertNull(evidence.uniqueComposer(listOf("Address", "", "Search prompt")))
        assertNull(evidence.uniqueComposer(listOf("Prompt", "プロンプト")))
    }
}
