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

    @Test fun publicEventsAndCallerFormats() {
        val expected = mapOf(
            "log_initialized" to "", "manual_save_test" to "", "research_button_pressed" to "",
            "invalid_query" to "", "x_not_foreground" to "",
            "research_started" to "queries=2", "query_started" to "index=0; length=4",
            "search_navigation" to "index=0; outcome=READY|index=1; outcome=BLOCKED|index=2; outcome=EXHAUSTED",
            "search_input_retry" to "attempt=3", "search_empty_verified" to "index=0",
            "search_results_verified" to "index=1",
            "research_stopped" to ("search_navigation_failed; index=0|search_input_missing|" +
                "search_input_or_submission_unconfirmed|results_observation=BLOCKED|" +
                "results_observation=WRONG_WINDOW|results_observation=TIMED_OUT|" +
                "result_surface_changed; page=1|result_surface_changed_after_capture; page=2|" +
                "scroll_unavailable; page=3|stopped_by_user|exception"),
            "screen_capture" to ("page=1; text_candidate=true; saved=true|page=2; text_candidate=true; saved=false|" +
                "page=3; text_candidate=false; saved=true|page=4; text_candidate=false; saved=false"),
            "capture_unavailable" to "page=2; screenshot failed or timed out",
            "local_image_regions" to "page=0; linked=3",
            "identified_records" to "page=0; added=1; updated=2",
            "candidates" to "page=1; count=2147483647",
            "vision_result" to "screen_relevant|screen_unrelated|screen_uncertain",
            "image_likes_timeout" to "page=2", "image_likes_saved" to "page=2; count=0",
            "image_likes_error" to "", "vision_error" to "",
            "scroll" to "page=1; success=true|page=2; success=false",
            "research_finished" to "current=true|current=false",
            "results_opened" to "activity", "results_open_error" to ""
        )
        assertEquals(expected.keys, XDiagnosticEvent.values().map { it.name.lowercase() }.toSet())
        expected.forEach { (event, examples) ->
            for (input in examples.split('|')) assertEquals(event, input, detail(event, input))
            assertEquals("", detail(event, "SyntheticException: FakeSecret"))
        }
    }
}
