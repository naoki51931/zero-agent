package com.zeroagent.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import com.zeroagent.app.openrouter.StrictJson

/** A single OpenRouter completion request. No retry, model fallback, or raw error text. */
internal class OpenRouterActionGateway(private val journal: UsageJournal, private val transport: Transport) {
    constructor(transport: Transport) : this(usageJournal, transport)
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
        private val clock = System::nanoTime
        const val MAX_RESPONSE_BYTES = 192_000L
        fun validModel(id: String) = modelPattern.matches(id)
        private val modelPattern = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:~+-]{0,120}$")
    }

    suspend fun complete(
        apiKey: String, model: String, messages: JSONArray, reasoning: JSONObject? = null,
        purpose: UsagePurpose = UsagePurpose.OTHER
    ): Outcome {
        val source = if (reasoning == null) purpose else
            currentCoroutineContext()[PlanUsage]?.purpose ?: UsagePurpose.PLAN
        val ticket = journal.start(source)
        var report = UsageReport(UsageStatus.NOT_SENT)
        var receipt: String? = null
        var dispatched = false
        try {
            val key = apiKey.trim()
            if (key.isBlank() || key.length > 512 || key.any { it.code !in 33..126 } ||
                !modelPattern.matches(model) || messages.length() !in 1..20) {
                return Outcome.Failed(Failure.CONFIGURATION)
            }
            val body = JSONObject().put("model", model).put("messages", messages)
            if (reasoning != null) body.put("reasoning", reasoning)
            val payload = body.toString()
            currentCoroutineContext().ensureActive()
            val started = clock()
            dispatched = true
            report = UsageReport(UsageStatus.TRANSPORT)
            val reply = transport.send(key, payload)
            currentCoroutineContext().ensureActive()
            val result = when (reply.code) {
                401, 403 -> Outcome.Failed(Failure.AUTHORIZATION)
                429 -> Outcome.Failed(Failure.RATE_LIMITED)
                200 -> parse(reply, model)
                else -> Outcome.Failed(Failure.HTTP)
            }
            val observation = if (result is Outcome.Content) ReportedUsage(reply.body).read() else null
            currentCoroutineContext().ensureActive()
            if (clock() - started >= 20_000_000_000L) {
                report = UsageReport(UsageStatus.TIMEOUT)
                return Outcome.Failed(Failure.TIMEOUT)
            }
            if (observation != null) {
                report = observation.first
                receipt = observation.second
            } else {
                report = UsageReport(when {
                    reply.code != 200 -> UsageStatus.HTTP
                    reply.oversized || reply.body.length > MAX_RESPONSE_BYTES -> UsageStatus.OVERSIZED
                    else -> UsageStatus.INVALID
                })
            }
            return result
        } catch (e: CancellationException) {
            if (dispatched) report = UsageReport(UsageStatus.CANCELLED)
            throw e
        } catch (_: SocketTimeoutException) {
            report = UsageReport(UsageStatus.TIMEOUT)
            return Outcome.Failed(Failure.TIMEOUT)
        } catch (_: IOException) {
            return Outcome.Failed(Failure.TRANSPORT)
        } finally {
            journal.finish(ticket, report, receipt)
        }
    }

    private fun parse(reply: Reply, selectedModel: String): Outcome {
        if (reply.oversized || reply.body.length > MAX_RESPONSE_BYTES)
            return Outcome.Failed(Failure.OVERSIZED)
        return try {
            StrictJson(reply.body).requireObject()
            val root = JSONObject(reply.body)
            if (root.has("error") || root.opt("model") != selectedModel)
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
            if (message.has("error")) return Outcome.Failed(Failure.INVALID_RESPONSE)
            val text = message.opt("content") as? String
            if (text.isNullOrBlank()) Outcome.Failed(Failure.EMPTY_RESPONSE)
            else Outcome.Content(text)
        } catch (_: Exception) {
            Outcome.Failed(Failure.INVALID_RESPONSE)
        }
    }
}

internal val completionGateway = OpenRouterActionGateway(OkHttpOpenRouterActionTransport())

internal suspend fun requestCompletion(
    key: String, model: String, messages: JSONArray, reasoning: JSONObject? = null,
    purpose: UsagePurpose = UsagePurpose.OTHER
): String = when (val result = completionGateway.complete(key, model, messages, reasoning, purpose)) {
    is OpenRouterActionGateway.Outcome.Content -> result.value
    is OpenRouterActionGateway.Outcome.Failed -> error("OpenRouterを停止しました（${result.reason}）。自動再送しません")
}
