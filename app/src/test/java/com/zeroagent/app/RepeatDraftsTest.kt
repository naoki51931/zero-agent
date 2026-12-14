package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RepeatDraftsTest {
    @Test fun recreateByDraftIdWithoutApplying() {
        val fields = mutableMapOf("a" to "7", "b" to "20")
        val retained = RepeatDrafts(fields)
        fields.clear()
        assertEquals("20", retained.initialText("b"))
        assertEquals("1", retained.initialText("new"))
        assertEquals("7", retained.initialText("a"))
        assertEquals("1", RepeatDrafts().initialText("a"))
    }

    @Test fun discardInvalidOrUnidentifiedInput() {
        for (text in listOf("", "0", "1", "21", "007", "other")) {
            assertEquals("1", RepeatDrafts(mapOf("a" to text)).initialText("a"))
        }
        assertEquals("1", RepeatDrafts(mapOf("" to "7")).initialText(""))
    }
}
