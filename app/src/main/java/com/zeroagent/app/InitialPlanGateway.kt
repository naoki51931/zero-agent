package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class InitialPlanDisplay(val text: String, val title: String, val steps: List<String>)

internal class InitialPlanGateway(
    private val request: suspend (String, String, String, String) -> String
) {
    suspend fun onClick(
        apiKey: String, model: String, objective: String, reasoning: String,
        onStatus: (String) -> Unit,
        onReady: (InitialPlanDisplay) -> Unit
    ) {
        onStatus("PLANNING")
        val display = try {
            currentCoroutineContext().ensureActive()
            val text = request(apiKey, model, objective, reasoning)
            require(text.isNotBlank())
            val plan = InitialPlanDisplay(text, titleFromPlan(text, objective), stepsFromPlan(text))
            currentCoroutineContext().ensureActive()
            plan
        } catch (cancelled: CancellationException) {
            onStatus("CANCELLED")
            throw cancelled
        } catch (_: Exception) {
            onStatus("FAILED")
            return
        }
        onReady(display)
        onStatus("PLAN READY")
    }
}

internal fun stepsFromPlan(plan: String): List<String> {
    val lines = plan.lines().map { it.trim() }
    val numbered = lines.filter { it.matches(Regex("^(?:[0-9]{1,2}[.．)、:]|[-•]\\s+|ステップ[0-9０-９]+).*")) }
        .map { it.replace(Regex("^[0-9]{1,2}[.．)、:]\\s*"), "").replace(Regex("^[-•]\\s*"), "") }
        .filter { it.length >= 8 && it != "---" }.take(12)
    return numbered.ifEmpty {
        lines.filter { it.length >= 12 && !it.startsWith("#") && it != "---" }.take(8)
    }.ifEmpty { listOf("目標を確認し、必要な情報を検索する") }
}
internal fun titleFromPlan(plan: String, goal: String): String {
    val candidate = plan.lines().map { it.trim().trimStart('#', ' ', '*') }
        .firstOrNull { it.isNotBlank() && !it.matches(Regex("^[0-9]+[.．)、].*")) }
        .orEmpty().ifBlank { goal }
    return candidate.replace(Regex("^[【「『]|[】」』]$"), "").take(45)
}
