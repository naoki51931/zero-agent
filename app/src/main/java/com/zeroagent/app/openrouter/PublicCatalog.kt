package com.zeroagent.app.openrouter

import java.io.IOException
import java.net.ProtocolException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*

internal const val CATALOG_BYTES = 4_194_304L
internal const val CATALOG_URL = "https://openrouter.ai/api/v1/models"
internal val publicCatalog by lazy { PublicCatalog() }

private class SingleGet {
    val sent = AtomicBoolean()
}

internal fun catalogClient(): OkHttpClient = OkHttpClient.Builder()
    .callTimeout(15, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .connectTimeout(5, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        if (request.tag(SingleGet::class.java)?.sent?.compareAndSet(false, true) != true)
            throw ProtocolException("Repeated catalog request")
        // Reject even 503 Retry-After: 0 before OkHttp can start a follow-up connection.
        chain.proceed(request).also {
            if (it.code != 200) {
                it.close()
                throw ProtocolException("Catalog HTTP failure")
            }
        }
    }.build()

internal class PublicCatalog(private val calls: Call.Factory = catalogClient()) {
    suspend fun fetch(): List<OpenRouterModel> =
        withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine<List<OpenRouterModel>> { continuation ->
                val request = Request.Builder().url(CATALOG_URL).get()
                    .header("Accept", "application/json")
                    .tag(SingleGet::class.java, SingleGet()).build()
                val call = calls.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                if (!continuation.isActive) return@suspendCancellableCoroutine
                fun fail() {
                    if (continuation.isActive) continuation.resumeWithException(IOException("一覧取得失敗"))
                }
                try {
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) = fail()

                        override fun onResponse(call: Call, response: Response) {
                            val models = try {
                                response.use {
                                    if (!continuation.isActive) return
                                    require(it.code == 200)
                                    val body = requireNotNull(it.body)
                                    val length = body.contentLength()
                                    require(length in -1L..CATALOG_BYTES)
                                    val source = body.source()
                                    require(!source.request(CATALOG_BYTES + 1))
                                    val bytes = source.readByteArray()
                                    require(length == -1L || length == bytes.size.toLong())
                                    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
                                    CatalogJson(text.toString()).read()
                                }
                            } catch (_: Exception) {
                                fail()
                                return
                            }
                            if (continuation.isActive) continuation.resume(models)
                        }
                    })
                } catch (_: Exception) {
                    fail()
                }
            }
        } ?: throw IOException("一覧取得時間超過")
}

/** Main-thread owner. A cancelled job cannot publish into a newer request. */
internal class CatalogLoader(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> List<OpenRouterModel>,
    private val publish: (List<OpenRouterModel>?, String, Boolean) -> Unit,
    private val now: () -> Long = System::nanoTime
) {
    private var active: Job? = null
    private var last: Long? = null

    fun click() {
        val time = now()
        if (active != null || last?.let { time - it < 600_000_000L } == true) return
        last = time
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val models = fetch()
                ensureActive()
                if (active === coroutineContext.job)
                    publish(models, "公開一覧を取得しました（${models.size}件）。利用権限・料金は未確認です", false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isActive && active === coroutineContext.job)
                    publish(null, "一覧を取得できませんでした。設定は変更していません", false)
            } finally {
                if (active === coroutineContext.job) active = null
            }
        }
        active = job
        publish(null, "公開一覧を取得中…", true)
        job.start()
    }

    fun cancel() {
        val job = active ?: return
        active = null
        job.cancel()
        publish(null, "一覧取得を中止しました", false)
    }
}
