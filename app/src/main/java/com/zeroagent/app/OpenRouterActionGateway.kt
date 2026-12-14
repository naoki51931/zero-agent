package com.zeroagent.app

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A single OpenRouter completion request. No retry, model fallback, or raw error text. */
internal class OpenRouterActionGateway(private val transport: Transport) {
    fun interface Transport { suspend fun send(apiKey: String, payload: String): Reply }
    class Reply(val code: Int, val body: String = "", val oversized: Boolean = false,
                val retryAfterSeconds: Long? = null)
    sealed interface Outcome {
        class Content(val value: String) : Outcome
        data class Failed(val reason: Failure, val retryAfterSeconds: Long? = null) : Outcome {
            fun stop(): Nothing = error(when (reason) {
                Failure.INSUFFICIENT_CREDITS ->
                    "OpenRouterのクレジット不足（HTTP 402）で停止しました。アカウントの残高とAPIキーの利用上限を確認してください。"
                Failure.AUTHORIZATION -> "OpenRouterの認証またはアクセス権限を確認してください。"
                Failure.RATE_LIMITED -> {
                    val hint = retryAfterSeconds?.let { "再試行の目安は約${it}秒後です。" }
                        ?: "時間をおいてから再度お試しください。"
                    "OpenRouterのレート制限（HTTP 429）で停止しました。自動再試行は行いません。$hint"
                }
                Failure.TRANSPORT -> "OpenRouterとの通信に失敗しました。"
                Failure.TIMEOUT -> "OpenRouterとの通信がタイムアウトしました。"
                Failure.HTTP -> "OpenRouterでHTTPエラーが発生しました。"
                else -> "OpenRouterの操作提案を中止しました（${reason.name}）。自動再試行は行いません"
            })
        }
    }
    enum class Failure {
        CONFIGURATION, AUTHORIZATION, INSUFFICIENT_CREDITS, RATE_LIMITED, HTTP, TRANSPORT, TIMEOUT,
        OVERSIZED, INVALID_RESPONSE, EMPTY_RESPONSE, TRUNCATED, UNSUPPORTED_FINISH
    }
    companion object {
        const val MAX_RESPONSE_BYTES = 192_000L
        private val modelPattern = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:~+-]{0,120}$")
    }

    suspend fun complete(apiKey: String, model: String, messages: JSONArray): Outcome {
        val key = apiKey.trim()
        val selectedModel = model.trim()
        if (key.isBlank() || key.length > 512 || key.any { it.code !in 33..126 } ||
            !modelPattern.matches(selectedModel) || messages.length() !in 1..20) {
            return Outcome.Failed(Failure.CONFIGURATION)
        }
        val payload = JSONObject().put("model", selectedModel).put("messages", messages).toString()
        currentCoroutineContext().ensureActive()
        val reply = try {
            transport.send(key, payload)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            return Outcome.Failed(Failure.TIMEOUT)
        } catch (_: IOException) {
            return Outcome.Failed(Failure.TRANSPORT)
        } finally {
            // A transport may finish normally or throw IOException after stop.
            currentCoroutineContext().ensureActive()
        }
        return when (reply.code) {
            401, 403 -> Outcome.Failed(Failure.AUTHORIZATION)
            402 -> Outcome.Failed(Failure.INSUFFICIENT_CREDITS)
            429 -> Outcome.Failed(Failure.RATE_LIMITED, reply.retryAfterSeconds)
            !in 200..299 -> Outcome.Failed(Failure.HTTP)
            else -> parse(reply)
        }
    }

    private fun parse(reply: Reply): Outcome {
        if (reply.oversized || reply.body.length > MAX_RESPONSE_BYTES)
            return Outcome.Failed(Failure.OVERSIZED)
        return try {
            val choices = JSONObject(reply.body).optJSONArray("choices")
            val choice = choices?.takeIf { it.length() == 1 }?.optJSONObject(0)
                ?: return Outcome.Failed(Failure.INVALID_RESPONSE)
            when (choice.opt("finish_reason")) {
                "length" -> return Outcome.Failed(Failure.TRUNCATED)
                "stop", null, JSONObject.NULL -> Unit
                else -> return Outcome.Failed(Failure.UNSUPPORTED_FINISH)
            }
            val message = choice.optJSONObject("message") ?: return Outcome.Failed(Failure.INVALID_RESPONSE)
            val text = message.opt("content") as? String
            if (text.isNullOrBlank()) Outcome.Failed(Failure.EMPTY_RESPONSE)
            else Outcome.Content(text)
        } catch (_: JSONException) {
            Outcome.Failed(Failure.INVALID_RESPONSE)
        }
    }
}
