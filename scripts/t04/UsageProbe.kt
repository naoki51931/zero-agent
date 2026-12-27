package com.zeroagent.app

import com.zeroagent.app.openrouter.OpenRouterClient
import kotlinx.coroutines.*
import org.json.*
import java.io.IOException

private var test = ""
private var route = ""
private var count = 0
private var time = 0L
fun fakeTime() = time

internal class OkHttpOpenRouterActionTransport : OpenRouterActionGateway.Transport {
    override suspend fun send(apiKey:String,payload:String): OpenRouterActionGateway.Reply {
        count++
        check(apiKey==key && key !in payload && JSONObject(payload).getString("model")==opus)
        check(!JSONObject(payload).has("usage"))
        val body = when(route) {
            "action" -> """{"type":"none"}"""
            "goal" -> """{"status":"achieved","evidence":"Report: complete"}"""
            "draft" -> """{"prompt":"synthetic character sample"}"""
            "batch","likes" -> "[]"
            else -> "relevant example"
        }
        val cost = when(test) {
            "zero" -> "0"
            "negative" -> "-0.1"
            "string" -> "\"0\""
            "null" -> "null"
            "digits" -> "1e-1000"
            else -> "0.123456789012345678901"
        }
        val tokens = """"prompt_tokens":4,"completion_tokens":5,"total_tokens":9"""
        val currency = when(test) {
            "unitless" -> ""
            "conflict" -> """"currency":"USD","unit":"credits","""
            else -> """"currency":"USD","""
        }
        val usage = when(test) {
            "absent" -> ""
            "badSum" -> """"usage":{"cost":1,"currency":"USD",${tokens.replace(":9",":8")}},"""
            "duplicate" -> """"usage":{"cost":1,"cost":2,"currency":"USD"},"""
            else -> """"usage":{"cost":$cost,$currency$tokens},"""
        }
        val id = if(test=="noId") "" else """"id":"gen-test-$count","""
        val model = if(test=="mismatch") "fake/other" else opus
        val response = """{$id$usage"model":"$model","choices":[{"finish_reason":"stop","message":{"content":${JSONObject.quote(body)}}}]}"""
        when(test) {
            "cancel" -> throw CancellationException(key)
            "disconnect" -> throw IOException(key)
            "late" -> time += 21_000_000_000L
        }
        return OpenRouterActionGateway.Reply(if(test=="http") 402 else 200,response,test=="oversize")
    }
}

fun main(args:Array<String>) = runBlocking {
    val client = OpenRouterClient()
    val vision = ResearchVisionReviewer(Context())
    for (path in listOf("plan","update","action","goal","image","review","verdict","likes","batch","draft")) {
        route=path
        for (case in listOf("reported","zero","absent","negative","string","null","digits","unitless","conflict",
            "badSum","noId","duplicate","mismatch","cancel","disconnect","late","http","oversize")) {
            test=case
            val before=count
            val ok = try {
                when(path) {
                    "plan", "update" -> client.createPlan(key,opus,if (path=="plan") "goal" else "goal previous answer")
                    "action" -> BrowserAgent.suggest(key,opus,"sample","inventory")
                    "goal" -> check(BrowserAgent.verifyGoal(key,opus,"Check Report","Report: complete"))
                    "image" -> BrowserAgent.analyzeScreenshot(key,opus,"sample",byteArrayOf(0))
                    "review" -> vision.review(key,opus,"goal","query","uri")
                    "verdict" -> vision.reviewVerdict(key,opus,"goal","query","uri")
                    "likes","batch" -> vision.extractLikes(key,opus,"query","uri")
                    "draft" -> CharacterDraftPlanner.select(LocalSettings(),JSONArray().put(JSONObject().put("text","sample")))
                }
                true
            } catch (_:Exception) { false }
            check(count-before==1)
            val state=observed()
            val expected = when (case) {
                "reported","zero" -> "REPORTED"
                "string" -> "TYPE"
                "null" -> "NULL_VALUE"
                "digits" -> "RANGE"
                "unitless" -> "UNIT"
                "badSum" -> "CONFLICT"
                "noId" -> "NO_ID"
                "duplicate","mismatch" -> "INVALID"
                "cancel" -> "CANCELLED"
                "disconnect" -> "TRANSPORT"
                "late" -> "TIMEOUT"
                "oversize" -> "OVERSIZED"
                else -> case.uppercase()
            }
            check(state == if (args.single()=="old") "NO_DISPLAY" else expected)
            check(ok == (case !in setOf("duplicate","mismatch","cancel","disconnect","late","http","oversize")))
            println("${args.single()} $path $case ${count-before} $ok $state")
        }
    }
}
