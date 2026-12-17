package com.zeroagent.app

import org.json.JSONArray
import org.json.JSONObject

/** Display evidence only. Never infer a generation step or permission to resume. */
internal data class DraftPosition(val status: String, val review: String? = null)

internal fun draftPosition(row: JSONObject, uniqueIds: Set<String>): DraftPosition {
    val unknown = DraftPosition("中断位置は情報不足")
    val id = row.opt("id") as? String ?: return unknown
    if (id.isBlank() || id !in uniqueIds) return unknown
    val status = row.opt("status")
    if (status == "awaiting_image" && !row.has("image_path") && !row.has("image_paths")) {
        return DraftPosition("awaiting_image")
    }
    if (status != "ready_for_post_review") return unknown
    val path = row.opt("image_path") as? String ?: return unknown
    if (row.has("image_paths")) {
        val paths = row.optJSONArray("image_paths") ?: return unknown
        if (paths.length() == 0 || paths.opt(paths.length() - 1) != path) return unknown
        for (i in 0 until paths.length()) {
            val entry = paths.opt(i) as? String ?: return unknown
            if (entry.substringAfterLast('/') != "draft_${id}_${i + 1}.img") return unknown
        }
    } else if (path.substringAfterLast('/') != "draft_$id.png") {
        return unknown
    }
    return DraftPosition("ready_for_post_review", "画像保存済み・次工程の投稿レビュー待ち。自動投稿は行いません。")
}

internal fun uniqueDraftIds(rows: JSONArray): Set<String> =
    (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.opt("id") as? String }
        .groupingBy { it }.eachCount().filterValues { it == 1 }.keys
