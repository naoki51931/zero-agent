package com.zeroagent.app.openrouter

import java.io.IOException
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PlanResponseTest {
    // A valid JSON prefix makes accepting buffered bytes on failure observable.
    private val prefix = """{"choices":[{"message":{"content":"新しい企画"}}]}"""

    private class BodySource(prefix: String, val failure: IOException?) :
        ForwardingSource(Buffer().writeUtf8(prefix)) {
        var reads = 0
        var closes = 0

        override fun read(sink: Buffer, byteCount: Long): Long {
            reads++
            if (reads == 2) {
                if (failure != null) throw failure
                sink.writeByte(10)
                return 1
            }
            return super.read(sink, byteCount)
        }

        override fun close() {
            closes++
            super.close()
        }
    }

    private fun response(source: BodySource) = Response.Builder()
        .request(Request.Builder().url("https://example.invalid/").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(source.buffer().asResponseBody(contentLength = prefix.toByteArray().size + 1L))
        .build()

    @Test fun interruptedBodyCannotReplacePlanEvenWithParseablePrefix() {
        val disconnect = IOException("body interrupted")
        val source = BodySource(prefix, disconnect)
        var plan = "既存の企画"
        val thrown = assertThrows(IOException::class.java) {
            plan = response(source).use { readPlanContent(it) }
        }
        assertSame(disconnect, thrown)
        assertEquals("既存の企画", plan)
        assertEquals(2, source.reads)
        assertEquals(1, source.closes)
    }

    @Test fun completeBodyReturnsPlanAfterEof() {
        val source = BodySource(prefix, null)
        assertEquals("新しい企画", response(source).use { readPlanContent(it) })
        assertEquals(3, source.reads)
        assertEquals(1, source.closes)
    }
}
