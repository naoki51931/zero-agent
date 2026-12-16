package com.zeroagent.app

import android.content.Context
import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Metadata remains on this device; never included in the OpenRouter upload path. */
internal object XLocalImageAssociations {
    private const val KEY = "xLocalImageAssociations"
    private const val LIMIT = 180
    private val post = Regex("[0-9]{5,25}")
    private val hash = Regex("[0-9a-f]{64}")

    suspend fun record(context: Context, screenshotUri: String, anchors: List<Anchor>): Int =
        withContext(Dispatchers.IO) {
            val settings = runCatching { LocalSettings(context) }.getOrNull() ?: return@withContext 0
            record(screenshotUri, anchors, { settings.get(KEY, "[]") },
                { settings.putAllDurably(KEY to it) })
        }

    private fun validUri(uri: String) = uri.startsWith("content://") &&
        uri.substringAfter("content://").substringBefore('/').isNotBlank() && '|' !in uri

    // Serialize the entire read/validate/write cycle across settings instances.
    @Synchronized
    fun record(
        screenshotUri: String,
        anchors: List<Anchor>,
        read: () -> String,
        write: (String) -> Boolean
    ): Int = runCatching {
        if (!validUri(screenshotUri) || anchors.size !in 1..32) return 0
        val raw = read()
        // JSONTokener also uses NUL to signal end of input.
        if (raw.isBlank() || '\u0000' in raw) return 0
        val source = JSONTokener(raw)
        val old = source.nextValue() as? JSONArray ?: return 0
        if (source.nextClean() != '\u0000' || old.length() > LIMIT) return 0
        val entries = mutableListOf<JSONObject>()
        val regions = mutableMapOf<String, MutableList<Pair<String, Box>>>()

        fun accept(uri: String, id: String, mediaHash: String, box: Box): Boolean {
            if (!validUri(uri) || !post.matches(id) || !hash.matches(mediaHash) || !box.isValid()) return false
            val screen = regions.getOrPut(uri) { mutableListOf() }
            if (screen.any { (h, area) -> h == mediaHash || area.overlaps(box) }) return false
            screen.add(mediaHash to box)
            return true
        }

        // Never rebuild a damaged history from a partial set of rows.
        for (i in 0 until old.length()) {
            val row = old.getJSONObject(i)
            val uri = row.get("screenshotUri") as String
            val id = row.get("postId") as String
            val mediaHash = row.get("mediaHash") as String
            val box = Box(row.get("left") as Int, row.get("top") as Int,
                row.get("right") as Int, row.get("bottom") as Int)
            if (row.get("key") != "$uri|$id|$mediaHash" || !accept(uri, id, mediaHash, box)) return 0
            entries.add(row)
        }
        // A capture is recorded in one batch. Never extend a replayed URI with newer anchors.
        if (screenshotUri in regions) return 0
        for (a in anchors) {
            if (!a.card.contains(a.media) || !accept(screenshotUri, a.postId, a.mediaHash, a.media)) return 0
            val key = "$screenshotUri|${a.postId}|${a.mediaHash}"
            entries.add(JSONObject().put("key", key).put("screenshotUri", screenshotUri)
                .put("postId", a.postId).put("mediaHash", a.mediaHash)
                .put("left", a.media.left).put("top", a.media.top)
                .put("right", a.media.right).put("bottom", a.media.bottom))
        }
        if (!write(JSONArray(entries.takeLast(LIMIT)).toString())) return 0
        anchors.size
    }.getOrDefault(0)
}
