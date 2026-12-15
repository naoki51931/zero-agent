package com.zeroagent.app.openrouter

import org.junit.Assert.assertEquals
import org.junit.Test

class InitialPlanResponseTest {
    private fun response(reason: String, content: String = "\"本文\"") =
        """{"choices":[{$reason"message":{"content":$content}}]}"""

    @Test fun complete() {
        assertEquals(InitialPlanResponse.Ready("本文"), parseInitialPlan(response(""""finish_reason":"stop",""")))
    }

    @Test fun lengthDiscardsEvenPlausibleText() {
        val body = response(""""finish_reason":"length","native_finish_reason":"stop",""")
        assertEquals(InitialPlanResponse.Truncated, parseInitialPlan(body))
        assertEquals(InitialPlanResponse.Truncated, parseInitialPlan("""{"choices":[{"finish_reason":"length"}]}"""))
    }

    @Test fun legacyReasonsWithText() {
        for (reason in listOf("", """"finish_reason":null,""", """"finish_reason":"future",""")) {
            assertEquals(InitialPlanResponse.Ready("本文"), parseInitialPlan(response(reason)))
        }
    }

    @Test fun invalidResponsesNeverReturnText() {
        for (body in listOf("secret", "{}", """{"choices":[]}""", """{"choices":[{}]}""",
            response("", "null"), response("", "123"), response("", "\"  \""), response("", "[]"),
            response(""""finish_reason":42,"""), response(""""error":{"message":"secret"},"""),
            response("").replaceFirst("{", """{"error":"secret","""),
            response(""""finish_reason":"error","""), response(""""finish_reason":"tool_calls","""),
            response(""""finish_reason":"content_filter","""))) {
            assertEquals(InitialPlanResponse.Invalid, parseInitialPlan(body))
        }
    }
}
