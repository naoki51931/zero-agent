package com.zeroagent.app.openrouter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FollowupPlanTest {
    private fun response(content: String, fields: String = "") =
        """{"choices":[{$fields"message":{"content":$content}}]}"""

    @Test fun keepsOriginalText() {
        for (fields in listOf("", "\"finish_reason\":null,", "\"finish_reason\":\"stop\",")) {
            assertEquals(" 本文\n", readFollowupPlan(response("""" 本文\n"""", fields) + " \n"))
        }
    }

    @Test fun rejectsCoercionAndBlankText() {
        for (value in listOf("\"\"", "\"　\\n\"", "1", "false", "null", "{}", "[]")) {
            assertThrows(IllegalArgumentException::class.java) { readFollowupPlan(response(value)) }
        }
    }

    @Test fun rejectsIncompleteOrFailedResponseEvenWithText() {
        val good = response("\"本文\"")
        for (reason in listOf("\"length\"", "\"error\"", "\"content_filter\"", "\"null\"", "42")) {
            assertThrows(IllegalArgumentException::class.java) {
                readFollowupPlan(response("\"本文\"", "\"finish_reason\":$reason,"))
            }
        }
        for (bad in listOf(good + " {}", good.replaceFirst("{", "{\"error\":{},"), response("\"本文\"", "\"error\":{},"))) {
            assertThrows(IllegalArgumentException::class.java) { readFollowupPlan(bad) }
        }
    }
}
