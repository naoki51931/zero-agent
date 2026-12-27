package com.zeroagent.app.openrouter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.zeroagent.app.requestCompletion
import org.json.JSONArray
import org.json.JSONObject

data class OpenRouterModel(val id: String, val name: String)

class OpenRouterClient {
    suspend fun fetchModels(): List<OpenRouterModel> = publicCatalog.fetch()

    suspend fun createPlan(apiKey: String, model: String, objective: String, reasoningEffort: String = "high"): String = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "OpenRouter API key is required" }
        val system = """
            You are the central planning brain of ZERO AGENT.
            ZERO AGENT tests whether autonomous AI agents can create legitimate economic value from zero initial capital using general-purpose service connectors, while retaining human control for sensitive or human-only actions.
            Do not reduce the task to social-media posting. Start from the user's actual objective, identify useful value to create, choose capabilities and connected services, execute supported actions, measure results, learn and iterate.
            Think in capabilities such as GENERATE_TEXT, GENERATE_IMAGE, PUBLISH_TEXT, PUBLISH_IMAGE, CREATE_PRODUCT, READ_CONTENT and READ_METRICS rather than hard-coding a service.
            AGENT automates supported actions. HUMAN gives control to the person. HYBRID automates supported actions but hands off login, CAPTCHA, identity checks, consent, important payments and unsupported UI operations.
            Never bypass safeguards, CAPTCHA, service restrictions or pretend automated activity is human activity. Respect law, copyright, platform rules and anti-spam requirements. Never expose passwords, wallet seeds/private keys or raw session cookies.
            Planning loop: OBSERVE -> PLAN -> POLICY CHECK -> ACT -> MEASURE -> LEARN -> OBSERVE.
            Respond in Japanese. Begin with 「企画の理解」, then give a concrete actionable plan and distinguish AI actions, connector actions and Human Takeover.
        """.trimIndent()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", "ZERO AGENTで達成したい目的: $objective"))
        requestCompletion(apiKey, model, messages, JSONObject().put("effort", reasoningEffort))
    }
}
