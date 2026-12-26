package com.zeroagent.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** A single OpenRouter completion request. No retry, model fallback, or raw error text. */
internal class OpenRouterActionGateway(private val transport: Transport) {
    fun interface Transport { suspend fun send(apiKey: String, payload: String): Reply }
    class Reply(val code: Int, val body: String = "", val oversized: Boolean = false)
    sealed interface Outcome {
        class Content(val value: String) : Outcome
        data class Failed(val reason: Failure) : Outcome
    }
    enum class Failure {
        CONFIGURATION, AUTHORIZATION, RATE_LIMITED, HTTP, TRANSPORT, TIMEOUT,
        OVERSIZED, INVALID_RESPONSE, EMPTY_RESPONSE, TRUNCATED, UNSUPPORTED_FINISH
    }
    companion object {
        const val MAX_RESPONSE_BYTES = 192_000L
        fun validModel(id: String) = modelPattern.matches(id)
        private val modelPattern = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:~+-]{0,120}$")
    }

    suspend fun complete(apiKey: String, model: String, messages: JSONArray, reasoning: JSONObject? = null): Outcome {
        val key = apiKey.trim()
        val selectedModel = model.trim()
        if (key.isBlank() || key.length > 512 || key.any { it.code !in 33..126 } ||
            !modelPattern.matches(selectedModel) || messages.length() !in 1..20) {
            return Outcome.Failed(Failure.CONFIGURATION)
        }
        val body = JSONObject().put("model", selectedModel).put("messages", messages)
        if (reasoning != null) body.put("reasoning", reasoning)
        currentCoroutineContext().ensureActive()
        val reply = try {
            transport.send(key, body.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (_: SocketTimeoutException) {
            return Outcome.Failed(Failure.TIMEOUT)
        } catch (_: IOException) {
            return Outcome.Failed(Failure.TRANSPORT)
        }
        currentCoroutineContext().ensureActive()
        return when (reply.code) {
            401, 403 -> Outcome.Failed(Failure.AUTHORIZATION)
            429 -> Outcome.Failed(Failure.RATE_LIMITED)
            !in 200..299 -> Outcome.Failed(Failure.HTTP)
            else -> parse(reply, selectedModel, reasoning != null)
        }
    }

    private fun parse(reply: Reply, selectedModel: String, planning: Boolean): Outcome {
        if (reply.oversized || reply.body.length > MAX_RESPONSE_BYTES)
            return Outcome.Failed(Failure.OVERSIZED)
        return try {
            val tokens = JSONTokener(reply.body)
            val root = JSONObject(tokens)
            // The plan itself can be free text. Its HTTP envelope must be complete.
            if (planning && (tokens.nextClean() != '\u0000' || '\u0000' in reply.body))
                return Outcome.Failed(Failure.INVALID_RESPONSE)
            if (root.has("error") || (root.has("model") && root.opt("model") != selectedModel))
                return Outcome.Failed(Failure.INVALID_RESPONSE)
            val choices = root.optJSONArray("choices")
            val choice = choices?.takeIf { it.length() == 1 }?.optJSONObject(0)
                ?: return Outcome.Failed(Failure.INVALID_RESPONSE)
            if (choice.has("error")) return Outcome.Failed(Failure.INVALID_RESPONSE)
            when (choice.opt("finish_reason")) {
                "length" -> return Outcome.Failed(Failure.TRUNCATED)
                "stop" -> Unit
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

internal val completionGateway = OpenRouterActionGateway(OkHttpOpenRouterActionTransport())

internal suspend fun requestCompletion(
    key: String, model: String, messages: JSONArray, reasoning: JSONObject? = null
): String = when (val result = completionGateway.complete(key, model, messages, reasoning)) {
    is OpenRouterActionGateway.Outcome.Content -> result.value
    is OpenRouterActionGateway.Outcome.Failed -> error("OpenRouterを停止しました（${result.reason}）。自動再送しません")
}
