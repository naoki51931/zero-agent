package com.zeroagent.app.openrouter

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InitialPlanAndroidJsonTest {
    @Test fun rejectsAndroidCoercionAndTrailingComments() {
        assertEquals("42", JSONObject("""{"content":42}""").getString("content"))
        fun body(value: String) = """{"choices":[{"message":{"content":$value}}]}"""
        for (value in listOf("42", "false", "null", "[]", "{}")) {
            assertThrows(IllegalArgumentException::class.java) { initialPlanText(body(value)) }
        }
        val json = body("\"案\\n次\"")
        assertEquals("案\n次", initialPlanText(json + " \r\n\t"))
        assertThrows(IllegalArgumentException::class.java) { initialPlanText(json + "/*extra*/") }
    }
}
