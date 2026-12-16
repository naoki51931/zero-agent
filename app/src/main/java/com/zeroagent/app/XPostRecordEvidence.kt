package com.zeroagent.app

import java.net.URI
import java.util.Locale

/** Strictly separates visible, identified records from unverified screen/OCR candidates. */
internal object XPostRecordEvidence {
    data class Status(val id: String, val url: String, val author: String)
    data class Record(val status: Status, val content: String, val likes: Long, val likesEstimated: Boolean = true)
    private val hosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com")
    private val cardIds = setOf("tweet", "tweet_card", "tweet_container", "tweet_root")
    private val statusPath = Regex("^/([A-Za-z0-9_]{1,15})/status/([0-9]{5,25})/?$")
    private val sensitive = Regex("(?i)password|passcode|authentication code|パスワード|暗証番号|認証コード")

    fun status(raw: String): Status? = runCatching {
        val uri = URI(raw.trim())
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!uri.scheme.equals("https", true) || host !in hosts || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443)) return null
        val m = statusPath.matchEntire(uri.rawPath ?: return null) ?: return null
        val author = m.groupValues[1].lowercase(Locale.ROOT)
        val id = m.groupValues[2]
        Status(id, "https://x.com/$author/status/$id", author)
    }.getOrNull()

    fun fromCard(resourceId: String, body: String, description: String): Record? {
        val prefix = "com.twitter.android:id/"
        if (!resourceId.startsWith(prefix) || resourceId.removePrefix(prefix) !in cardIds) return null
        val content = body.trim()
        if (content.isBlank() || content.length > 2_000 || sensitive.containsMatchIn(content) ||
            status(content) != null || XLikeCount.label(content) != null || description.length > 6_000) return null
        // Accept only separate semantic lines in the description of the same verified card.
        // Never lift the first URL or count from a post body or a neighboring card.
        val parts = description.lineSequence().filter { it.isNotBlank() }.toList()
        val links = parts.mapNotNull(::status).distinct()
        if (links.size != 1) return null
        val count = XLikeCount.singleLabel(parts.asSequence()) ?: return null
        if (count.value > 1_000_000_000L) return null
        return Record(links.single(), content, count.value, count.estimated)
    }

    /** Conflicting records for one ID in one observation remain unverified, not arbitrary winners. */
    fun deduplicate(records: List<Record>): List<Record> =
        records.groupBy { it.status.id }.values.mapNotNull { group -> group.distinct().singleOrNull() }
}
