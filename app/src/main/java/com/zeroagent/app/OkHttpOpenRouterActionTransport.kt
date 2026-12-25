package com.zeroagent.app

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Fixed provider endpoint; redirects or automatic transport retries cannot send a second request. */
internal class OkHttpOpenRouterActionTransport(
    private val planRequest: Boolean = false,
    interceptor: okhttp3.Interceptor? = null
) : OpenRouterActionGateway.Transport {
    private class SendOnce { val sent = AtomicBoolean(false) }

    private val client = OkHttpClient.Builder()
        .apply { if (interceptor != null) addInterceptor(interceptor) }
        .callTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val gate = chain.request().tag(SendOnce::class.java) ?: throw ProtocolException("Missing request guard")
            if (!gate.sent.compareAndSet(false, true)) throw ProtocolException("Second provider request refused")
            chain.proceed(chain.request())
        }
        .build()

    override suspend fun send(apiKey: String, payload: String): OpenRouterActionGateway.Reply =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder()
                .url("https://openrouter.ai/api/v1/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .apply { if (planRequest) header("X-Title", "Zero Agent Android") }
                .tag(SendOnce::class.java, SendOnce())
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    if (e is InterruptedIOException)
                        continuation.resumeWithException(SocketTimeoutException())
                    else continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!continuation.isActive) return
                            val body = it.body
                            val reply = if (!it.isSuccessful || body == null) OpenRouterActionGateway.Reply(it.code)
                            else {
                                val source = body.source()
                                val oversized = body.contentLength() > OpenRouterActionGateway.MAX_RESPONSE_BYTES ||
                                    source.request(OpenRouterActionGateway.MAX_RESPONSE_BYTES + 1)
                                val text = when {
                                    oversized -> ""
                                    !planRequest -> source.readUtf8()
                                    else -> {
                                        val bytes = source.readByteArray()
                                        if (body.contentLength() >= 0 && bytes.size.toLong() != body.contentLength())
                                            throw ProtocolException("Incomplete plan response")
                                        Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                                    }
                                }
                                OpenRouterActionGateway.Reply(it.code, text, oversized)
                            }
                            if (continuation.isActive) continuation.resume(reply)
                        }
                    } catch (e: IOException) { onFailure(call, e) }
                }
            })
        }
}
