package com.zeroagent.app.openrouter

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InitialPlanHttpTest {
    private fun plan(body: String, code: Int = 200): String = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("fixture").body(body.toResponseBody()).build()
        }.build()
        OpenRouterClient(http).createPlan("fixture", "fixture", "目的")
    }

    private fun envelope(value: String, extra: String = "") =
        """{"choices":[{"message":{"content":$value}$extra}]}"""

    @Test fun preservesFreeText() {
        for (extra in listOf("", ""","finish_reason":"stop"""", ""","finish_reason":null""")) {
            val json = envelope(""""  日本語の案\n次の行 }  """", extra)
            assertEquals("  日本語の案\n次の行 }  ", plan(json + " \t\r\n"))
        }
    }

    @Test fun rejectsInvalidBodyAndTypes() {
        for (value in listOf("\"\"", "\"　 \\n\"", "null", "42", "true", "{}", "[]")) {
            assertThrows(Exception::class.java) { plan(envelope(value)) }
        }
    }

    @Test fun rejectsIncompleteOrAdditionalData() {
        val json = envelope("\"案\"")
        for (body in listOf("", "[]", "{}", """{"choices":[]}""", """{"choices":[{"message":{}}]}""",
            json.dropLast(1), json + "{}", json + " text", json + "//comment", json + "\u0000",
            envelope("\"部分案\"", ""","finish_reason":"length""""))) {
            assertThrows(Exception::class.java) { plan(body) }
        }
        assertThrows(IllegalStateException::class.java) { plan(json, 500) }
    }
}
