package com.zeroagent.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Metadata remains on this device; never included in the OpenRouter upload path. */
internal object XLocalImageAssociations {
    private const val KEY = "xLocalImageAssociations"

    @Synchronized
    fun record(context: Context, screenshotUri: String, anchors: List<XImageAssociationGuard.Anchor>): Int {
        if (!screenshotUri.startsWith("content://") || anchors.isEmpty()) return 0
        val settings = LocalSettings(context)
        val old = runCatching { JSONArray(settings.get(KEY, "[]")) }.getOrElse { JSONArray() }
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
        return if (added > 0 && runCatching { settings.put(KEY, JSONArray(entries.takeLast(180)).toString()) }.isSuccess) added else 0
    }
}
