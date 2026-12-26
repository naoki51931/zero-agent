package com.zeroagent.app.openrouter

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.*
import okio.*

private const val marker = "fictional-marker"
private const val id = "anthropic/claude-opus-5.5"
private const val good = """{"data":[{"id":"$id","name":"Example"}]}"""
private class Trial(val event: String) {
    val gets = AtomicInteger()
    val posts = AtomicInteger()
    val auth = AtomicInteger()
    val cancels = AtomicInteger()
    val started = CompletableDeferred<Unit>()
    val release = CountDownLatch(1)
}
@Volatile private lateinit var trial: Trial

fun synthetic() = OkHttpClient.Builder()
    .eventListener(object : EventListener() {
        override fun canceled(call: Call) { trial.cancels.incrementAndGet() }
    })
    .addInterceptor { chain ->
        val t = trial
        val request = chain.request()
        if (request.method == "GET") t.gets.incrementAndGet() else t.posts.incrementAndGet()
        if (request.header("Authorization") != null) t.auth.incrementAndGet()
        check(request.url.toString() == CATALOG_URL && request.body == null)
        t.started.complete(Unit)
        check(t.release.await(4, TimeUnit.SECONDS))
        val n = t.event
        val text = when (n) {
            "idle", "timeout" -> throw SocketTimeoutException(marker)
            "disconnect" -> throw IOException(marker)
            "invalid" -> "{"
            "trailing" -> good + "x"
            "empty" -> ""
            "emptyData" -> """{"data":[]}"""
            "mixed" -> good.replace("}]", "},null]")
            "long" -> good.replace("Example", "x".repeat(257))
            "many" -> """{"data":[${(0..4096).joinToString { """{"id":"a/$it"}""" }}]}"""
            "below", "exact", "above" -> good.padEnd(CATALOG_BYTES.toInt() +
                when (n) { "below" -> -1; "exact" -> 0; else -> 1 })
            else -> if (n.toIntOrNull() == null) good else marker
        }
        val body = object : ResponseBody() {
            val stream = object : ForwardingSource(Buffer().writeUtf8(text)) {
                override fun read(sink: Buffer, byteCount: Long) = super.read(sink, minOf(byteCount, 997L))
            }.buffer()
            override fun source() = stream
            override fun contentLength() = when(n) {
                "lied" -> 1L
                "hugeHeader" -> CATALOG_BYTES + 1
                else -> -1L
            }
            override fun contentType(): MediaType? = null
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(n.toIntOrNull() ?: 200).message(marker).body(body)
            .header("Location","https://invalid.invalid/").header("Retry-After","0").build()
    }

fun main(): Unit = runBlocking {
    val idle = listOf("launch","launchNoKey","rotate","resume","select","keyChange","manual")
    val stale = listOf("switch","editKey","cancel","stopResume","finish")
    val normal = listOf("click","noKey","burst","below","exact","chunked")
    val failures = listOf("301","302","307","308","401","402","429","500","503",
        "idle","timeout","disconnect","lied","hugeHeader","invalid","trailing","empty",
        "emptyData","mixed","many","long","above")
    println("version event GET POST Call.cancel auth raw staleOrInvalid normal")
    for (new in listOf(false,true)) for (event in idle + stale + normal + failures) {
        val t = Trial(event)
        trial = t
        val owner = CoroutineScope(coroutineContext + SupervisorJob())
        val key = if (event in listOf("launchNoKey","noKey")) "" else marker
        val ui = Fields(owner, new, key)
        // Old Compose button can receive two queued taps before recomposition.
        if (event !in idle || (!new && event in listOf("launch","launchNoKey","rotate"))) ui.click()
        if (event == "burst") ui.click()
        if (event in stale) {
            withTimeout(4000) { t.started.await() }
            if (new && event !in listOf("switch","editKey")) ui.catalog.cancel()
            if (event == "finish") owner.cancel()
        }
        when(event) {
            "switch", "select" -> ui.select(OpenRouterModel("sample/other", "Other"))
            "editKey", "keyChange" -> ui.changeKey("other-fictional")
            "manual" -> ui.manual()
        }
        t.release.countDown()
        withTimeout(5000) { owner.coroutineContext.job.children.toList().joinAll() }
        owner.cancel()
        val shown = ui.models.firstOrNull()?.id.orEmpty()
        val raw = marker in ui.modelLoadMessage
        check(ui.result == "existing")
        check(ui.model == when {
            event in listOf("switch","select") -> "sample/other"
            new && event == "manual" -> "sample/manual"
            else -> "sample/saved"
        })
        val bad = shown != "old" && event in stale + failures
        val valid = shown == id && event in normal
        if (new) {
            check(t.gets.get() == if (event in idle) 0 else 1)
            check(t.cancels.get() == if (event in stale) 1 else 0)
            check(!bad && !raw && t.auth.get() == 0 && t.posts.get() == 0 && valid == (event in normal))
        }
        println(listOf(if(new) "new" else "old", event, t.gets, t.posts, t.cancels, t.auth,
            raw.compareTo(false), bad.compareTo(false), valid.compareTo(false)).joinToString(" "))
    }
    kotlin.system.exitProcess(0)
}
