package com.zeroagent.app.openrouter

import org.json.JSONException
import org.json.JSONObject

internal sealed interface InitialPlanResponse {
    data class Ready(val text: String) : InitialPlanResponse
    object Truncated : InitialPlanResponse
    object Invalid : InitialPlanResponse
}

internal fun parseInitialPlan(body: String): InitialPlanResponse {
    val root = try {
        JSONObject(body)
    } catch (_: JSONException) {
        return InitialPlanResponse.Invalid
    }
    if (!root.isNull("error")) return InitialPlanResponse.Invalid
    val choice = root.optJSONArray("choices")?.optJSONObject(0) ?: return InitialPlanResponse.Invalid
    when (val reason = choice.opt("finish_reason")) {
        "length" -> return InitialPlanResponse.Truncated
        "error", "content_filter", "tool_calls" -> return InitialPlanResponse.Invalid
        // Keep accepting legacy text responses with missing, null or unknown string reasons.
        else -> if (!choice.isNull("finish_reason") && reason !is String) return InitialPlanResponse.Invalid
    }
    if (!choice.isNull("error")) return InitialPlanResponse.Invalid
    val text = choice.optJSONObject("message")?.opt("content") as? String
    return if (text.isNullOrBlank()) InitialPlanResponse.Invalid else InitialPlanResponse.Ready(text)
}
