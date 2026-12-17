package com.zeroagent.app

import org.json.JSONArray

internal class CharacterDraftDisplay(source: JSONArray) {
    val rows = (source.length() - 1 downTo 0).mapNotNull { source.optJSONObject(it) }
    private val skipped = source.length() - rows.size
    val heading = when {
        skipped == 0 -> "保存済み生成案: ${rows.size} 件"
        rows.isEmpty() -> "保存済み生成案: 表示できる生成案はありません（表示できない項目 $skipped 件）"
        else -> "保存済み生成案: ${rows.size} 件（表示できない項目 $skipped 件）"
    }
}

internal sealed interface DraftScreen {
    data class Editable(val display: CharacterDraftDisplay) : DraftScreen
    data class Preview(val heading: String, val titles: List<String>) : DraftScreen
    data object Failed : DraftScreen
}
