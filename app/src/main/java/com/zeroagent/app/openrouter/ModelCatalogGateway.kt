package com.zeroagent.app.openrouter

/** Manual refresh only. The existing client owns HTTP, parsing and cancellation. */
internal class ModelCatalogGateway(private val client: OpenRouterClient) {
    suspend fun fetchModels(apiKey: String): List<OpenRouterModel> = client.fetchModels(apiKey)
}
