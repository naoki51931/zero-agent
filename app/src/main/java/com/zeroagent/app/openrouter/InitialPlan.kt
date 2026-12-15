package com.zeroagent.app.openrouter

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal sealed interface PlanResult {
    data class Success(val content: String) : PlanResult
    enum class Error(val message: String) : PlanResult {
        TIMEOUT("企画生成の通信が時間切れになりました。自動再送はしません。"),
        FAILED("企画生成に失敗しました。自動再送はしません。")
    }
}

internal fun planClient() = OkHttpClient.Builder()
    .retryOnConnectionFailure(false)
    .followRedirects(false)
    .followSslRedirects(false)
    .addNetworkInterceptor { chain ->
        // Also block HTTP follow-ups such as 503 with Retry-After: 0.
        val sent = chain.request().tag(AtomicBoolean::class.java)
        if (sent?.compareAndSet(false, true) != true) throw ProtocolException()
        chain.proceed(chain.request())
    }.build()

internal class InitialPlan(
    private val transport: Call.Factory = planClient(),
    private val now: () -> Long = System::nanoTime
) {
    // Same total budget as OkHttpOpenRouterActionTransport for chat/completions.
    // OkHttp still enforces its separate default 10s timeout on each read.
    private val limitMs = 20_000L

    suspend fun run(request: () -> Request): PlanResult {
        val start = now()
        fun expired() = now() - start >= limitMs * 1_000_000
        val result = withTimeoutOrNull(limitMs) {
            try {
                val call = transport.newCall(request().newBuilder()
                    .tag(AtomicBoolean::class.java, AtomicBoolean()).build())
                if (expired()) return@withTimeoutOrNull PlanResult.Error.TIMEOUT
                suspendCancellableCoroutine<PlanResult> { pending ->
                    pending.invokeOnCancellation { call.cancel() }
                    if (!pending.isActive) return@suspendCancellableCoroutine
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (pending.isActive) pending.resume(failure(e))
                        }

                        override fun onResponse(call: Call, response: Response) {
                            val reply = try {
                                response.use {
                                    if (!pending.isActive) return
                                    if (it.code == 408) return@use PlanResult.Error.TIMEOUT
                                    if (!it.isSuccessful) return@use PlanResult.Error.FAILED
                                    val content = planContent(it.body?.string().orEmpty())
                                    if (content.isBlank()) PlanResult.Error.FAILED else PlanResult.Success(content)
                                }
                            } catch (e: Exception) {
                                failure(e)
                            }
                            pending.resume(reply)
                        }
                    })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
            }
        }
        return if (result == null || expired()) PlanResult.Error.TIMEOUT else result
    }

    private fun failure(e: Exception) =
        if (e is InterruptedIOException) PlanResult.Error.TIMEOUT else PlanResult.Error.FAILED
}
