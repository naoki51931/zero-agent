package com.zeroagent.app.openrouter

import org.json.JSONObject

internal enum class ImageInput(val label: String) {
    SUPPORTED("対応"), UNSUPPORTED("非対応"), UNKNOWN("未確認")
}

internal data class ModelListResult(val models: List<OpenRouterModel>, val imageInput: ImageInput)

// Only the original, unnormalised response can establish identity before distinctBy.
internal fun imageInputFor(success: Boolean, root: JSONObject?, selected: String): ImageInput {
    val unknown = ImageInput.UNKNOWN
    if (!success || selected.isBlank() || selected != selected.trim() || root == null || root.has("error")) return unknown
    val data = root.optJSONArray("data") ?: return unknown
    var match: JSONObject? = null
    for (i in 0 until data.length()) {
        val row = data.optJSONObject(i) ?: continue
        if (row.opt("id") != selected) continue
        if (match != null) return unknown
        match = row
    }
    val inputs = match?.optJSONObject("architecture")?.optJSONArray("input_modalities") ?: return unknown
    if (inputs.length() == 0) return unknown
    var image = false
    for (i in 0 until inputs.length()) {
        when (inputs.opt(i)) {
            "image" -> image = true
            "text", "audio", "file", "video" -> Unit
            else -> return unknown
        }
    }
    return if (image) ImageInput.SUPPORTED else ImageInput.UNSUPPORTED
}
