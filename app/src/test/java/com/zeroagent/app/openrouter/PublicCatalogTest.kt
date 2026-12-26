package com.zeroagent.app.openrouter

import java.io.IOException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.*
import org.junit.Assert.*
import org.junit.Test

class PublicCatalogTest {
    private val sample = """{"data":[{"id":"a/b","name":"Sample","cost":{"a":1.2e-3},"x":[null,false,true]}]}"""

    private class FakeCall(private val input: Request) : Call {
        lateinit var callback: Callback
        var cancellations = 0
        override fun request() = input
        override fun execute(): Response = error("no sync calls")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() { cancellations++ }
        override fun isExecuted() = ::callback.isInitialized
        override fun isCanceled() = cancellations > 0
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = error("no retry")
        fun answer(body: ResponseBody, code: Int = 200) {
            callback.onResponse(this, Response.Builder().code(code).message("fictional-marker")
                .request(input).protocol(Protocol.HTTP_1_1).body(body)
                .header("Retry-After", "0").header("Location", "https://invalid.invalid/").build())
        }
    }

    private class Chunked(val bytes: ByteArray, val declared: Long = -1) : ResponseBody() {
        var closed = false
        val stream = object : ForwardingSource(Buffer().write(bytes)) {
            override fun read(sink: Buffer, byteCount: Long) = super.read(sink, minOf(701L, byteCount))
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun source() = stream
        override fun contentLength() = declared
        override fun contentType(): MediaType? = null
    }

    private suspend fun checkReply(body: ResponseBody, valid: Boolean = false, code: Int = 200) = coroutineScope {
        val calls = mutableListOf<FakeCall>()
        val client = PublicCatalog { FakeCall(it).also(calls::add) }
        val result = async(start = CoroutineStart.UNDISPATCHED) { runCatching { client.fetch() } }
        val call = calls.single()
        val request = call.request()
        assertEquals("GET", request.method)
        assertEquals("https://openrouter.ai/api/v1/models", request.url.toString())
        assertNull(request.body)
        assertEquals(setOf("Accept"), request.headers.names())
        call.answer(body, code)
        val reply = result.await()
        assertEquals(1, calls.size)
        if (valid) assertEquals(listOf(OpenRouterModel("a/b", "Sample")), reply.getOrThrow())
        else assertEquals("一覧取得失敗", reply.exceptionOrNull()?.message)
        if (body is Chunked) assertTrue(body.closed)
    }

    @Test fun fixedTransport() {
        val client = catalogClient()
        assertFalse(client.followRedirects || client.followSslRedirects || client.retryOnConnectionFailure)
        assertEquals(15000, client.callTimeoutMillis)
        assertEquals(5000, client.readTimeoutMillis)
        assertEquals(5000, client.connectTimeoutMillis)
        assertEquals(1, client.networkInterceptors.size)
    }

    @Test fun chunksAndDeclaredSizeNeverBypassActualLimit() = runBlocking {
        for (extra in -1..1) {
            val bytes = sample.padEnd(CATALOG_BYTES.toInt() + extra).toByteArray()
            checkReply(Chunked(bytes), extra <= 0)
            checkReply(Chunked(bytes, 1))
        }
        checkReply(Chunked(sample.toByteArray(), CATALOG_BYTES + 1))
        checkReply(Chunked(sample.toByteArray(), sample.length.toLong()), true)
        checkReply(Chunked(byteArrayOf(0xc3.toByte())))
    }

    @Test fun httpAndInvalidCatalogNeverReplaceOldList() = runBlocking {
        for (code in listOf(204, 206, 301, 302, 307, 308, 401, 402, 429, 500, 503))
            checkReply("fictional-marker".toResponseBody(), code = code)
        val row = """{"id":"a/b"}"""
        for (text in listOf("", "{}", sample.dropLast(1), sample + "x", "{data:[]}",
            """{"data":[]}""", """{"data":[$row,$row]}""", """{"data":[$row,null]}""",
            """{"data":[$row],"error":"fictional-marker"}""", """{"data":[$row],"data":[$row]}""",
            sample.replace("a/b", "invalid"), sample.replace("Sample", "\\uD800"),
            sample.replace("Sample", "a".repeat(257)), sample.replace("a/b", "b".repeat(257)),
            sample.replace("Sample","\\q"), sample.replace("1.2e-3","01"),
            sample.replace("true", "[".repeat(30) + "]".repeat(30)),
            """{"data":[${(0..4096).joinToString { """{"id":"a/$it"}""" }}]}"""))
            checkReply(text.toResponseBody())
    }

    @Test fun cancellationReleasesCallAndDiscardsLateBody() = runBlocking {
        lateinit var call: FakeCall
        val catalog = PublicCatalog { FakeCall(it).also { c -> call = c } }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { catalog.fetch(); fail() }
        job.cancelAndJoin()
        assertEquals(1, call.cancellations)
        val body = Chunked(sample.toByteArray())
        call.answer(body)
        assertTrue(body.closed)
    }

    @Test fun singleFlightAndStaleCompletionAfterRestart() = runBlocking {
        var clock = 0L
        var sends = 0
        var shown = "old"
        val late = CompletableDeferred<Unit>()
        val loader = CatalogLoader(this, {
            val id = ++sends
            if (id == 1) withContext(NonCancellable) { late.await() }
            listOf(OpenRouterModel("a/$id", "text"))
        }, { models, _, _ -> if (models != null) shown = models.single().id }, { clock })
        repeat(10) { loader.click() }
        yield()
        assertEquals(1, sends)
        loader.cancel()
        loader.click()
        yield()
        assertEquals("old", shown)
        clock += 700_000_000
        loader.click()
        yield()
        late.complete(Unit)
        yield()
        assertEquals(2, sends)
        assertEquals("a/2", shown)
    }

    @Test fun safeFailureKeepsCurrentState() = runBlocking {
        var message = ""
        val loader = CatalogLoader(this, { throw IOException("fictional-marker") }, { models, text, _ ->
            assertNull(models)
            message = text
        })
        loader.click()
        yield()
        assertFalse(message.contains("fictional-marker"))
        assertTrue(message.contains("変更していません"))
    }
}
