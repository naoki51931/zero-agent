package com.zeroagent.app

import org.json.JSONObject

/** Only fixed diagnostic labels and non-negative Int counters may reach either sink. */
internal enum class XDiagnosticEvent(vararg formats: String) {
    LOG_INITIALIZED, RESEARCH_BUTTON_PRESSED, INVALID_QUERY, X_NOT_FOREGROUND,
    RESEARCH_STARTED("queries=#"),
    QUERY_STARTED("index=#; length=#"),
    SEARCH_NAVIGATION("index=#; outcome=READY", "index=#; outcome=BLOCKED", "index=#; outcome=EXHAUSTED"),
    SEARCH_INPUT_RETRY("attempt=#"),
    SEARCH_EMPTY_VERIFIED("index=#"),
    SEARCH_RESULTS_VERIFIED("index=#"),
    RESEARCH_STOPPED(
        "search_navigation_failed; index=#", "search_input_missing",
        "search_input_or_submission_unconfirmed", "results_observation=BLOCKED",
        "results_observation=WRONG_WINDOW", "results_observation=TIMED_OUT",
        "result_surface_changed; page=#", "result_surface_changed_after_capture; page=#",
        "scroll_unavailable; page=#", "stopped_by_user", "exception"
    ),
    SCREEN_CAPTURE(
        "page=#; text_candidate=true; saved=true", "page=#; text_candidate=true; saved=false",
        "page=#; text_candidate=false; saved=true", "page=#; text_candidate=false; saved=false"
    ),
    CAPTURE_UNAVAILABLE("page=#; screenshot failed or timed out"),
    LOCAL_IMAGE_REGIONS("page=#; linked=#"),
    IDENTIFIED_RECORDS("page=#; added=#; updated=#"),
    CANDIDATES("page=#; count=#"),
    VISION_RESULT("screen_relevant", "screen_unrelated", "screen_uncertain"),
    IMAGE_LIKES_TIMEOUT("page=#"),
    IMAGE_LIKES_SAVED("page=#; count=#"),
    IMAGE_LIKES_ERROR, VISION_ERROR,
    SCROLL("page=#; success=true", "page=#; success=false"),
    RESEARCH_FINISHED("current=true", "current=false"),
    MANUAL_SAVE_TEST, RESULTS_OPENED("activity"), RESULTS_OPEN_ERROR;

    private val schemas = formats.map { format ->
        format to Regex(format.split('#').joinToString("([0-9]{1,10})") { Regex.escape(it) })
    }

    private fun safeDetail(input: String): String {
        if (this == RESEARCH_STOPPED && input.startsWith("exception=")) return "exception"
        if (input.length > 240) return ""
        for ((format, pattern) in schemas) {
            val match = pattern.matchEntire(input) ?: continue
            var result = format
            for (digits in match.groupValues.drop(1)) {
                val count = digits.toIntOrNull() ?: return ""
                result = result.replaceFirst("#", count.toString())
            }
            return result
        }
        return ""
    }

    companion object {
        private val events = values().associateBy { it.name.lowercase() }

        fun row(at: Long, event: String, detail: String): String? {
            val stage = events[event] ?: return null
            return JSONObject().put("at", at).put("event", stage.name.lowercase())
                .put("detail", stage.safeDetail(detail)).toString()
        }
    }
}
