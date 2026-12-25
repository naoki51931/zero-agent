package com.zeroagent.app.openrouter

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.zeroagent.app.OkHttpOpenRouterActionTransport
import com.zeroagent.app.OpenRouterActionGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.SocketTimeoutException

/** Free text with reasoning.effort, unlike the action gateway's messages-only payload. */
internal class PlanGateway(
    private val transport: OpenRouterActionGateway.Transport = OkHttpOpenRouterActionTransport(planRequest = true)
) {
    private val json = GsonBuilder().setStrictness(Strictness.STRICT).create()

    suspend fun complete(key: String, model: String, body: String): String {
        require(key.isNotBlank() && key.all { it.code in 33..126 } && model.isNotBlank())
        currentCoroutineContext().ensureActive()
        val reply = try {
            transport.send(key, body)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            error("企画の応答待ち時間を超えました")
        } catch (_: Exception) {
            error("企画の通信に失敗しました")
        }
        currentCoroutineContext().ensureActive()
        when (reply.code) {
            402 -> error("企画の支払いを確認してください")
            429 -> error("企画の利用制限に達しました")
            !in 200..299 -> error("企画の要求に失敗しました")
        }
        check(!reply.oversized && reply.body.toByteArray().size <= OpenRouterActionGateway.MAX_RESPONSE_BYTES) {
            "企画の応答が大きすぎます"
        }
        return try {
            val root = json.fromJson(reply.body, JsonObject::class.java)
            val choice = root.getAsJsonArray("choices").single().asJsonObject
            val message = choice.getAsJsonObject("message")
            for (part in listOf(root, choice, message)) {
                require(part.get("error")?.isJsonNull != false)
            }
            val finish = choice.get("finish_reason")
            require(finish == null || finish.isJsonNull || finish.asString == "stop")
            val content = message.getAsJsonPrimitive("content")
            require(content.isString)
            content.asString.also { require(it.isNotBlank() && !it.contains(key)) }
        } catch (_: Exception) {
            error("企画の応答を確認できませんでした")
        }
    }
}
