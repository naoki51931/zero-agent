package com.zeroagent.app

import android.database.Cursor
import android.provider.DocumentsContract.Document

/** The asset ID hashes a URL, so it cannot authenticate the bytes of an undated SAF row. */
internal object SeaArtDownloadRows {
    data class Match(val status: String, val documentId: String? = null)

    fun select(rows: Cursor, expected: String, since: Long, used: Set<String>, now: Long): Match {
        if (expected.isBlank() || expected in used || since <= 0L) return Match("not_found")
        val lower = expected.lowercase()
        if (lower.startsWith("post_seaart_") ||
            lower.substringAfterLast('.', "") !in setOf("png", "jpg", "jpeg", "webp"))
            return Match("not_found")

        // A numbered sibling can veto an exact match, never identify a download.
        val stem = Regex.escape(expected.substringBeforeLast('.'))
        val extension = Regex.escape(expected.substringAfterLast('.'))
        val sibling = Regex("""$stem(?:\s*(?:\([0-9]+\)|（[0-9]+）))+\.$extension""", RegexOption.IGNORE_CASE)
        var hasSibling = false
        val id = rows.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
        val name = rows.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
        val mime = rows.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
        val time = rows.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
        val size = rows.getColumnIndexOrThrow(Document.COLUMN_SIZE)
        var found = false
        var result = Match("not_found")
        while (rows.moveToNext()) {
            val actual = rows.getString(name) ?: continue
            if (actual != expected) {
                if (!hasSibling && sibling.matches(actual)) hasSibling = true
                continue
            }
            // Count same-name rows before filtering stale or incomplete metadata.
            if (found) return Match("ambiguous")
            found = true
            if (rows.getString(mime) !in setOf("image/png", "image/jpeg", "image/webp") ||
                rows.isNull(size) || rows.getLong(size) !in 8L..20_000_000L) continue
            val modified = if (time < 0 || rows.isNull(time)) 0L else rows.getLong(time)
            if (modified <= 0L) {
                result = Match("missing_timestamp")
                continue
            }
            if (modified > now + 60_000L ||
                !SeaArtGenerationEvidence.matchesDownload(expected, actual, since, modified)) continue
            val documentId = rows.getString(id)
            if (!documentId.isNullOrBlank()) result = Match("matched", documentId)
        }
        if (hasSibling && result.documentId != null) return Match("ambiguous")
        return result
    }
}
