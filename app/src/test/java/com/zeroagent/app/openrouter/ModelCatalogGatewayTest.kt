package com.zeroagent.app.openrouter

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogGatewayTest {
    private val catalog = """{"data":[{"id":" z "},{"id":"a","name":"Alpha"},{"id":"a","name":"Other"},{"id":" "}]}"""

    // Replace the private HTTP client in this fixture only. Never proceed to the network.
    private fun compare(key: String, reply: (Interceptor.Chain) -> Response): Result<List<OpenRouterModel>> {
        val client = OpenRouterClient()
        val gateway = ModelCatalogGateway(client)
        var calls = 0
        val field = OpenRouterClient::class.java.getDeclaredField("client").apply { isAccessible = true }
        val original = field.get(client) as OkHttpClient
        field.set(client, original.newBuilder().addInterceptor { chain ->
            calls++
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("https://openrouter.ai/api/v1/models", request.url.toString())
            assertEquals("application/json", request.header("Accept"))
            assertEquals("Zero Agent Android", request.header("X-Title"))
            assertEquals(if (key.isBlank()) emptyList() else listOf("Bearer synthetic"), request.headers("Authorization"))
            assertEquals(original.connectTimeoutMillis, chain.connectTimeoutMillis())
            assertEquals(original.readTimeoutMillis, chain.readTimeoutMillis())
            assertEquals(original.writeTimeoutMillis, chain.writeTimeoutMillis())
            assertEquals(original.callTimeoutMillis.toLong(), chain.call().timeout().timeoutNanos() / 1_000_000)
            reply(chain)
        }.build())

        val direct = runCatching { runBlocking { client.fetchModels(key) } }
        assertEquals(1, calls)
        repeat(2) {
            val delegated = runCatching { runBlocking { gateway.fetchModels(key) } }
            assertEquals(it + 2, calls)
            assertEquals(direct.getOrNull(), delegated.getOrNull())
            assertEquals(direct.exceptionOrNull()?.javaClass, delegated.exceptionOrNull()?.javaClass)
            assertEquals(direct.exceptionOrNull()?.message, delegated.exceptionOrNull()?.message)
        }
        return direct
    }

    private fun Interceptor.Chain.response(code: Int, body: String) = Response.Builder()
        .request(request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
        .body(body.toResponseBody()).build()

    @Test fun preservesHeadersAndNormalizedModels() {
        for (key in listOf("", "  ", " synthetic ")) {
            val result = compare(key) { it.response(200, catalog) }
            assertEquals(listOf(OpenRouterModel("a", "Alpha"), OpenRouterModel("z", "z")), result.getOrThrow())
        }
    }

    @Test fun preservesHttpAndParseFailures() {
        val http = compare("") { it.response(429, "fixture") }
        assertEquals("モデル一覧取得失敗 HTTP 429: fixture", http.exceptionOrNull()?.message)
        val missing = compare("") { it.response(200, "{}") }
        assertEquals("OpenRouterのモデル一覧レスポンスを解析できませんでした", missing.exceptionOrNull()?.message)
    }

    @Test fun propagatesCancellationWithoutResending() {
        val result = compare(" synthetic ") { throw CancellationException("stop") }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }
}
