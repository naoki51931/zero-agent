package com.zeroagent.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XDiagnosticEventTest {
    private fun detail(event: String, input: String): String {
        val row = JSONObject(requireNotNull(XDiagnosticEvent.row(42, event, input)))
        assertEquals(3, row.length())
        assertEquals(42L, row.getLong("at"))
        assertEquals(event, row.getString("event"))
        return row.getString("detail")
    }

    @Test fun preservesCountersAndFixedReasons() {
        for ((event, input) in listOf(
            "identified_records" to "page=0; added=12; updated=3",
            "candidates" to "page=2; count=0",
            "research_stopped" to "results_observation=WRONG_WINDOW",
            "research_stopped" to "stopped_by_user",
            "research_stopped" to "scroll_unavailable; page=3",
            "search_navigation" to "index=0; outcome=READY"
        )) assertEquals(input, detail(event, input))
        assertEquals("exception", detail("research_stopped", "exception=FakeFailure: synthetic"))
    }

    @Test fun rejectsUntrustedFieldsAndFreeText() {
        assertNull(XDiagnosticEvent.row(42, "unknown\nFakeSecret", "post"))
        for (suffix in listOf("; extra=FakeSecret", "\r\nforged", "x".repeat(10000),
            " https://example.invalid/?key=FakeKey", "/synthetic/path", "00000000000")) {
            assertEquals("", detail("candidates", "page=1; count=2$suffix"))
        }
        assertEquals("", detail("vision_result", "架空の投稿本文"))
        assertEquals("", detail("vision_error", "SyntheticPrivateFailure"))
        assertEquals("", detail("research_stopped", "results_observation=Bearer FakeToken"))
        assertEquals("", detail("image_likes_saved", "page=1; count=2147483648"))
    }
}
