package com.zeroagent.app.openrouter

/** Initial text plans only. The bound client owns transport and response handling. */
internal class InitialPlanGateway(
    private val delegate: suspend (String, String, String, String) -> String
) {
    suspend fun createPlan(apiKey: String, model: String, objective: String, reasoningEffort: String): String =
        delegate(apiKey, model, objective, reasoningEffort)
}
