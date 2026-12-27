package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException

const val opus = "anthropic/claude-opus-5.5"
const val key = "fictional-marker"
class LocalSettings { fun get(name:String) = if(name=="model") opus else key }
object XResearchPriority { fun score(s:String) = 0 }
object Uri { fun parse(s:String) = s }
class Context {
    val contentResolver get() = this
    fun openInputStream(s:String) = byteArrayOf(-119,80,78,71,13,10,26,10).inputStream()
}
object Base64 {
    const val NO_WRAP = 0
    fun encodeToString(bytes:ByteArray, mode:Int) = "AAAA"
}

private var evidenceMode = false
private fun line() = if (scenario=="false") "goal: not started" else "goal: complete"
private var scenario = ""
private var path = ""
private var clock = 0L
private val sends = mutableListOf<String>()
private lateinit var job: Job
fun probe() = OkHttpClient.Builder().addInterceptor { chain ->
    val request = chain.request()
    check(request.url.toString() == "https://openrouter.ai/api/v1/" +
        if(path=="catalog") "models" else "chat/completions")
    check(request.header("Authorization") == "Bearer $key")
    val buf = okio.Buffer()
    request.body?.writeTo(buf)
    val body = buf.readUtf8()
    check(!body.contains(key))
    val model = if(body.isEmpty()) "-" else JSONObject(body).getString("model")
    check(model == if(path=="catalog") "-" else if(scenario=="other") "sample/selected" else opus)
    val kind = when {
        body.isEmpty() -> "GET"
        "image_url" in body -> "PNG"
        "screen-marker" in body -> "screen"
        else -> "text"
    }
    if(path in listOf("plan","update")) {
        check(JSONObject(body).getJSONObject("reasoning").getString("effort") == "high")
        check(("previous answer" in body) == (path=="update"))
    }
    sends.add(kind)
    val value = when {
        "Page inventory" in body -> """{"type":"none"}"""
        "Current observed" in body && evidenceMode -> JSONObject()
            .put("status",if(scenario=="false") "unmet" else "achieved").put("evidence",line()).toString()
        "Current observed" in body -> """{"completed":${scenario!="false"}}"""
        path=="likes" -> "[]"
        path=="draft" -> """{"prompt":"synthetic character sample"}"""
        else -> "relevant sample"
    }
    val choice = JSONObject().put("message",JSONObject().put("content",value))
    if(scenario!="partial") choice.put("finish_reason",if(scenario=="length") "length" else "stop")
    val root = JSONObject().put("model",if(scenario=="swap") "sample/wrong" else model)
        .put("choices",JSONArray().put(choice)).put("data",JSONArray().put(JSONObject().put("id",opus)))
    val payload = when(scenario) {
        "timeout" -> { clock += 20001; if(clock >= 20000) throw java.net.SocketTimeoutException(key) else root.toString() }
        "disconnect" -> throw IOException(key)
        "late" -> { clock += 21000; job.cancel(); root.toString() }
        "invalid" -> "{"
        "error" -> root.put("error",key).toString()
        "oversize" -> root.put("padding","a".repeat(192001)).toString()
        else -> if(scenario.toIntOrNull()!=null) key else root.toString()
    }
    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(scenario.toIntOrNull()?:200)
        .message("fake").header("Location","https://invalid.invalid/").body(payload.toResponseBody()).build()
}

fun main(args:Array<String>): Unit = runBlocking {
    evidenceMode = "evidence" in args
    val client = OpenRouterClient()
    val vision = ResearchVisionReviewer(Context())
    for(p in listOf("plan","update","image","review","likes","draft","action","goal","sequence","page","catalog")) {
        path=p
        for(s in listOf("ok","other","false","302","401","402","429","500","503","timeout","disconnect","partial","invalid","length","swap","error","oversize","late","before")) {
            if(p=="draft" && s=="other" || s=="false" && p!="sequence" || p=="page" && s!="ok" || p=="catalog" && s in listOf("partial","swap","length","false","oversize")) continue
            if (evidenceMode && (p !in listOf("goal","sequence") || s !in listOf("ok","other","false"))) continue
            scenario=s
            sends.clear()
            clock=0
            var accepted=false
            var exposed=false
            val work = launch(start=CoroutineStart.LAZY) {
                job = coroutineContext.job
                val m = if(s=="other") "sample/selected" else opus
                try {
                    when(p) {
                        "catalog" -> client.fetchModels(key)
                        "plan","update" -> client.createPlan(key,m,if(p=="plan") "goal" else "goal previous answer")
                        "image" -> BrowserAgent.analyzeScreenshot(key,m,"goal",byteArrayOf(0))
                        "review" -> vision.reviewVerdict(key,m,"goal","query","uri")
                        "likes" -> vision.extractLikes(key,m,"query","uri")
                        "draft" -> CharacterDraftPlanner.select(LocalSettings(),JSONArray().put(JSONObject().put("text","sample")))
                        "action" -> BrowserAgent.suggest(key,m,"goal","screen-marker")
                        "page" -> {
                            if(args[2].toBoolean()) BrowserAgent.verifyGoal(key,m,"goal","screen-marker")
                            if(args[0].toBoolean() && args[1].toBoolean()) BrowserAgent.analyzeScreenshot(key,m,"goal",byteArrayOf(0))
                            return@launch
                        }
                        else -> if(!BrowserAgent.verifyGoal(key,m,"goal",if(evidenceMode) "screen-marker\n"+line() else "screen-marker")) {
                            if(p=="goal") return@launch
                            BrowserAgent.suggest(key,m,"goal","screen-marker")
                        }
                    }
                    accepted=true
                } catch(e:Exception) { exposed=key in e.message.orEmpty() }
            }
            if(s=="before") work.cancel()
            work.join()
            if(args[2]=="false") {
                // G6 retires the five legacy true/false fixtures. Keep their original payloads.
                val retired = !evidenceMode && (p=="goal" || p=="sequence")
                check(accepted == (s in listOf("ok","other","false") && p!="page" && !retired)) { "$p $s" }
                check(!exposed)
                check(sends.size == when {
                    p=="page" || s=="before" -> 0
                    evidenceMode && s=="false" -> 2
                    else -> 1
                })
            }
            println("$p $s ${sends.size} ${sends.joinToString("+").ifEmpty{"-"}} $accepted $exposed $clock")
        }
    }
    kotlin.system.exitProcess(0)
}
