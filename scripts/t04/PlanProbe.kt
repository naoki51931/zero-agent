package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import kotlinx.coroutines.*
import org.json.*
import kotlin.coroutines.*
import java.io.IOException
import java.net.SocketTimeoutException

const val key = "fixture-key"
const val marker = "failure-marker"
const val opus = "anthropic/claude-opus-5.5"
const val fresh = "New plan\n1. A specific next action"
var clock = 0L
private val pending = mutableListOf<Continuation<OpenRouterActionGateway.Reply>>()
private val requests = mutableListOf<String>()

internal class OkHttpOpenRouterActionTransport : OpenRouterActionGateway.Transport {
    override suspend fun send(apiKey: String, payload: String): OpenRouterActionGateway.Reply {
        check(apiKey == key && !payload.contains(key) && !payload.contains("image_url"))
        val json = JSONObject(payload)
        check(json.getString("model") == opus && json.getJSONObject("reasoning").getString("effort") == "high")
        requests.add(json.getJSONArray("messages").getJSONObject(1).getString("content"))
        return suspendCoroutine { pending.add(it) }
    }
}

private fun finish(index: Int, outcome: String) {
    val waiter = pending[index]
    val text = when (outcome) {
        "empty" -> "  "
        "short" -> "案"
        "json" -> """{"plan":"text"}"""
        "obsolete" -> "obsolete"
        else -> fresh
    }
    val root = JSONObject().put("model",opus).put("choices",JSONArray().put(JSONObject()
        .put("finish_reason", if (outcome=="length") "length" else "stop")
        .put("message",JSONObject().put("content",text))))
    when(outcome) {
        "timeout" -> waiter.resumeWithException(SocketTimeoutException(marker))
        "disconnect" -> waiter.resumeWithException(IOException(marker))
        "exception" -> waiter.resumeWithException(IllegalStateException(marker))
        "invalid" -> waiter.resume(OpenRouterActionGateway.Reply(200,"{"))
        "structure" -> waiter.resume(OpenRouterActionGateway.Reply(200,"""{"choices":[{}]}"""))
        "trailing" -> waiter.resume(OpenRouterActionGateway.Reply(200,root.toString()+"junk"))
        else -> waiter.resume(OpenRouterActionGateway.Reply(outcome.toIntOrNull() ?: 200,
            if (outcome.toIntOrNull()!=null) marker else root.toString()))
    }
}

class Settings {
    val values = mutableMapOf<String,String>()
    fun put(name:String, value:String) { values[name] = value }
    fun putBatch(vararg items:Pair<String,String>) { values.putAll(items) }
    fun get(name:String, fallback:String="") = values[name] ?: fallback
}
object Lifecycle {
    enum class State { RESUMED, STOPPED }
    var currentState = State.RESUMED
}
open class Fields(val scope: CoroutineScope, empty:Boolean) {
    val lifecycle = Lifecycle
    val settings = Settings()
    val openRouter = OpenRouterClient()
    var status = "READY"
    var guideMessage = ""
    var apiKey = key
    var provider = "Claude"
    var model = opus
    var objective = "goal"
    var mode = "HYBRID"
    var reasoning = "high"
    var planning = false
    var result = if(empty) "" else "Old plan"
    var planTitle = result
    var followupAnswer = if(empty) "" else "draft"
    var guideSteps = if(empty) emptyList() else listOf("old step")
    var planExpanded = !empty
    var launches = 0
    var browserOpen = false
        set(value) { if(value) launches++; field=value }
    init {
        settings.putBatch("lastPlan" to result,"lastPlanTitle" to planTitle,"planFollowupDraft" to followupAnswer)
    }
}

fun main(args:Array<String>) = runBlocking {
    val new = args.single()=="new"
    val normal = listOf("ok","short","json")
    val failures = listOf("empty","length","invalid","structure","trailing","401","402","429","302","503","timeout","disconnect","exception")
    val events = listOf("edit","goal","key","model","mode","cancel","before","late","stop","rotation","exit",
        "restore","backup","burst","cross","oldSuccess","oldFailure","restoreOnly")
    for (kind in listOf("firstEmpty","firstOld","update")) for (test in normal + failures + events) {
        if (kind=="firstEmpty" && test=="cross") continue
        pending.clear()
        requests.clear()
        clock=0L
        Lifecycle.currentState=Lifecycle.State.RESUMED
        val owner = CoroutineScope(coroutineContext + SupervisorJob())
        val ui = Screen(owner,kind=="firstEmpty")
        val original = ui.result
        var expected = original
        var expectedDraft = ui.followupAnswer
        val update = kind=="update"
        fun click() { if(update) ui.update() else ui.first() }
        val race = test in listOf("oldSuccess","oldFailure")
        val success = test in normal || test in listOf("burst","cross") || race
        if (test!="restoreOnly") click()
        if (test=="burst") click()
        if (test=="cross") { if(update) ui.first() else ui.update() }
        if (test=="before") ui.cancelPlan()
        yield()
        if (test in listOf("goal","key","model","mode","cancel","stop","exit","rotation","restore") || race)
            ui.cancelPlan()
        when(test) {
            "edit" -> { ui.edit("edited"); expectedDraft="edited" }
            "goal" -> ui.objective="new goal"
            "key" -> ui.apiKey="other"
            "model" -> ui.model="sample/other"
            "mode" -> ui.mode="HUMAN"
            "late" -> clock=20_000_000_000L
            "stop" -> Lifecycle.currentState=Lifecycle.State.STOPPED
            "exit","rotation" -> owner.cancel()
            "restore","restoreOnly" -> {
                expected="Restored"
                expectedDraft="restored draft"
                ui.settings.putBatch("lastPlan" to expected,"lastPlanTitle" to expected,
                    "planFollowupDraft" to expectedDraft,"model" to opus,"apiKey" to key)
                ui.restore()
            }
            "backup" -> ui.saveCurrentPlanToSettings() // picker returns null
        }
        if (race) {
            clock=700_000_000L
            click()
            yield()
            finish(1,"ok")
            yield()
            finish(0,if(test=="oldSuccess") "obsolete" else "exception")
        } else for (i in pending.indices) finish(i,test)
        owner.coroutineContext.job.children.toList().joinAll()
        if (owner.isActive) ui.persist()
        owner.cancel()
        if (success) {
            expected = when(test) { "short" -> "案"; "json" -> """{"plan":"text"}"""; else -> fresh }
            if (new || update) expectedDraft=""
        }
        val expectedSteps = when {
            success || test.startsWith("restore") -> ui.stepsFromPlan(expected)
            original.isBlank() -> emptyList()
            else -> listOf("old step")
        }
        val title = if(success) ui.titleFromPlan(expected,"goal") else expected
        val wrong = (success && ui.status != "PLAN READY") || ui.result!=expected || ui.planTitle!=title || ui.guideSteps!=expectedSteps ||
            ui.followupAnswer!=expectedDraft || ui.launches!=(if(success) 1 else 0)
        val saved = ui.settings.get("lastPlan")==expected && ui.settings.get("lastPlanTitle")==title &&
            ui.settings.get("planFollowupDraft")==expectedDraft
        val leaked = listOf(ui.guideMessage,ui.result,ui.settings.get("lastPlan")).any { marker in it || key in it }
        val overwrite = test in failures && ui.result!=original
        val count = requests.size
        if (new) {
            check(!wrong && saved && !leaked) { "$kind $test" }
            check(count == when { race -> 2; test in listOf("before","restoreOnly") -> 0; else -> 1 })
            check(requests.all { ("Old plan" in it && "draft" in it)==update })
        }
        println(listOf(args.single(),kind,test,count,overwrite,wrong,ui.launches,saved,leaked,
            test in normal && !wrong).joinToString(" ") { if(it is Boolean) if(it) "1" else "0" else it.toString() })
    }
}
