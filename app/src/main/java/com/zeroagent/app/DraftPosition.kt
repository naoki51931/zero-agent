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
    return DraftPosition("画像参照あり（ファイル未確認）", "投稿前に画像と文章を手動で確認してください。自動投稿は行いません。")
}

internal fun uniqueDraftIds(rows: JSONArray): Set<String> =
    (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.opt("id") as? String }
        .groupingBy { it }.eachCount().filterValues { it == 1 }.keys

// The persisted state and scan's "imported" (also returned between sets)
// cannot identify the execution that produced all four images.
internal fun draftSaveNotice(state: String, pendingId: String, handoffId: String, uniqueIds: Set<String>): String? = when (state) {
    "x_post_review_pending" -> if (pendingId.isBlank() || pendingId != handoffId || pendingId !in uniqueIds) {
        "投稿対象を特定できません。今回の保存結果は未確認。"
    } else "今回の保存結果は未確認。投稿前に画像と文章を確認してください。"
    "generation_result_unknown", "download_result_unknown" ->
        "結果不明。今回の保存結果は未確認。"
    "awaiting_generate", "awaiting_download" -> "処理途中。今回の保存結果は未確認。"
    else -> null
}

internal fun manualImageNotice(saved: Boolean): String =
    if (saved) "手動で選択した画像1枚を端末内に保存しました。今回の4枚の完了は未確認です。"
    else "手動で選択した画像の保存は未確認です。"
