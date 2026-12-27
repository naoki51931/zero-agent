package com.zeroagent.app.openrouter

/** Validate the entire document. Keep only id/name, never a tree of untrusted metadata. */
internal class CatalogJson(text: String) : StrictJson(text, 131072) {
    private val models = linkedMapOf<String, OpenRouterModel>()
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:~+-]*")

    fun read(): List<OpenRouterModel> {
        fields { key ->
            when (key) {
                "error" -> error("catalog")
                "data" -> array { model() }
                else -> skip(1)
            }
        }
        space()
        require(pos == text.length && models.isNotEmpty())
        return models.values.sortedBy { it.name.lowercase() }
    }

    private fun model() {
        var id: String? = null
        var name: String? = null
        fields { key ->
            when (key) {
                "id" -> id = string(256)
                "name" -> name = string(256)
                else -> skip(3)
            }
        }
        val key = requireNotNull(id)
        require(modelId.matches(key) && key !in models)
        val label = name ?: key
        require(label.isNotBlank() && label.none { it.isISOControl() || it in '\u202a'..'\u202e' })
        models[key] = OpenRouterModel(key, label)
    }
}
