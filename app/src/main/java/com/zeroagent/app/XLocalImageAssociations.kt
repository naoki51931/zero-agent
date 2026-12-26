package com.zeroagent.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Metadata remains on this device; never included in the OpenRouter upload path. */
internal object XLocalImageAssociations {
    private const val KEY = "xLocalImageAssociations"

    private fun JSONArray.hasUri(uri: String) =
        (0 until length()).any { optJSONObject(it)?.optString("screenshotUri") == uri }

    @Synchronized
    fun unused(context: Context, uri: String): Boolean = runCatching {
        !JSONArray(LocalSettings(context).get(KEY, "[]")).hasUri(uri)
    }.getOrDefault(false)

    @Synchronized
    fun record(context: Context, screenshotUri: String, anchors: List<XImageAssociationGuard.Anchor>): Int {
        if (!screenshotUri.startsWith("content://") || anchors.isEmpty()) return 0
        val settings = LocalSettings(context)
        val old = runCatching { JSONArray(settings.get(KEY, "[]")) }.getOrElse { return 0 }
        if (old.hasUri(screenshotUri)) return 0
        val entries = (0 until old.length()).mapNotNull(old::optJSONObject).takeLast(180).toMutableList()
        val keys = entries.map { it.optString("key") }.toMutableSet()
        var added = 0
        for (a in anchors) {
            val key = "$screenshotUri|${a.postId}|${a.mediaHash}"
            if (!keys.add(key)) continue
            entries.add(JSONObject().put("key", key).put("screenshotUri", screenshotUri)
                .put("postId", a.postId).put("mediaHash", a.mediaHash)
                .put("left", a.media.left).put("top", a.media.top)
                .put("right", a.media.right).put("bottom", a.media.bottom))
            added++
        }
        if (added != anchors.size) return 0
        val confirmed = runCatching {
            settings.putAllDurably(KEY to JSONArray(entries.takeLast(180)).toString())
        }.getOrDefault(false)
        return if (confirmed) added else 0
    }
}
