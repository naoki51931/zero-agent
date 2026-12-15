package com.zeroagent.app.openrouter

import org.json.JSONObject

internal data class SelectionNotice(val id: String, val message: String)

internal fun checkSelection(id: String, models: List<OpenRouterModel>?): SelectionNotice? {
    if (id.isBlank()) return null
    return when {
        models.isNullOrEmpty() -> SelectionNotice(id, "選択中のモデルの掲載は未確認です。")
        models.any { it.id == id } -> null
        else -> SelectionNotice(id, "今回の一覧に選択中のモデルと同じIDが見つかりません。設定はそのままです。")
    }
}

internal fun parseModels(text: String, manualRefresh: Boolean): List<OpenRouterModel> {
    val root = JSONObject(text)
    val data = root.optJSONArray("data") ?: error("OpenRouterのモデル一覧レスポンスを解析できませんでした")
    // A partial list can still populate the startup picker, but cannot establish absence.
    if (manualRefresh) {
        require(data.length() > 0 && root.isNull("error") && !root.optBoolean("has_more"))
        require(root.isNull("next") && root.isNull("next_cursor"))
        require(root.optInt("total", data.length()) == data.length())
    }
    return buildList {
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i)
            if (manualRefresh) {
                val raw = item?.opt("id")
                require(raw is String && raw.isNotBlank() && raw.none { it.isWhitespace() })
            }
            if (item == null) continue
            val id = item.optString("id").trim()
            if (id.isNotBlank()) add(OpenRouterModel(id, item.optString("name", id)))
        }
    }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
}
