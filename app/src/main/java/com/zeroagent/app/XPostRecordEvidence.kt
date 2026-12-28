package com.zeroagent.app

import java.math.BigDecimal
import java.net.URI
import java.util.Locale

/** Strictly separates visible, identified records from unverified screen/OCR candidates. */
internal object XPostRecordEvidence {
    data class Status(val id: String, val url: String, val author: String)
    data class Record(val status: Status, val content: String, val likes: Long)
    private val hosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com")
    private val cardIds = setOf("tweet", "tweet_card", "tweet_container", "tweet_root")
    private val statusPath = Regex("^/([A-Za-z0-9_]{1,15})/status/([0-9]{5,25})/?$")
    private val numberPattern = """(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]+)?(?:\s*[KMB万億])?"""
    private val likeMetadata = listOf(
        Regex("^($numberPattern)\\s*(?:likes?|いいね)$", RegexOption.IGNORE_CASE),
        Regex("^(?:likes?|いいね)\\s*[:：]?\\s*($numberPattern)$", RegexOption.IGNORE_CASE)
    )
    private val sensitive = Regex("(?i)password|passcode|authentication code|パスワード|暗証番号|認証コード")

    private val escape = Regex("%([0-9A-Fa-f]{2})")
    private val invisible = Regex("[\\p{Cc}\\p{Cf}]")
    private val numericStatus = Regex("""(?i)(?:^|/|\s)status/\p{Nd}""")
    private val platformStatus = Regex("""(?i)(?<![\w-])(?:x|twitter)\.com[^\s?#]*/[^/\s?#]+/status(?:/|$|[?#])""")

    // Only a veto. Never use decoded or partial text to construct a post identity.
    fun hasStatusHint(value: String): Boolean {
        val decoded = escape.replace(value) { it.groupValues[1].toInt(16).toChar().toString() }
        val visible = invisible.replace(decoded, "")
        return numericStatus.containsMatchIn(visible) || platformStatus.containsMatchIn(visible)
    }

    fun isCard(resourceId: String): Boolean {
        val prefix = "com.twitter.android:id/"
        return resourceId.startsWith(prefix) && resourceId.removePrefix(prefix) in cardIds
    }

    fun status(raw: String): Status? = parseStatus(raw, rejectEmbedded = true)

    private fun parseStatus(raw: String, rejectEmbedded: Boolean): Status? = runCatching {
        val uri = URI(raw.trim(' '))
        if (rejectEmbedded && (hasStatusHint(uri.rawQuery.orEmpty()) || hasStatusHint(uri.rawFragment.orEmpty()))) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!uri.scheme.equals("https", true) || host !in hosts || uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443)) return null
        val m = statusPath.matchEntire(uri.rawPath ?: return null) ?: return null
        val author = m.groupValues[1].lowercase(Locale.ROOT)
        val id = m.groupValues[2]
        Status(id, "https://x.com/$author/status/$id", author)
    }.getOrNull()

    private fun parseCount(label: String): Long? {
        val raw = likeMetadata.firstNotNullOfOrNull { it.matchEntire(label)?.groupValues?.get(1) } ?: return null
        val s = raw.replace(",", "").replace(Regex("\\s+"), "").uppercase(Locale.ROOT)
        val m = Regex("^([0-9]+(?:\\.[0-9]+)?)([KMB万億]?)$").matchEntire(s) ?: return null
        val multiplier = when (m.groupValues[2]) {
            "K" -> 1_000L
            "M" -> 1_000_000L
            "B" -> 1_000_000_000L
            "万" -> 10_000L
            "億" -> 100_000_000L
            else -> 1L
        }
        return runCatching {
            m.groupValues[1].toBigDecimal().multiply(BigDecimal.valueOf(multiplier)).longValueExact()
                .takeIf { it in 0..1_000_000_000L }
        }.getOrNull()
    }

    private const val prefix = "com.twitter.android:id/"

    // A structural wrapper supplies no identity. Unknown containers end the scope.
    fun transparentLayout(resource: String, type: String, clickable: Boolean, body: String, description: String) =
        resource == prefix + "layout" && !clickable && body.isBlank() && description.isBlank() &&
            (type == "View" || type == "android.view.View" || type == "android.widget.FrameLayout")

    fun mediaLeaf(resource: String, type: String, children: Int) =
        resource.isEmpty() && children == 0 && (type == "ImageView" || type == "android.widget.ImageView")

    fun fromCard(resourceId: String, body: String, description: String): Record? {
        if (!isCard(resourceId)) return null
        val content = body.trim()
        if (content.isBlank() || content.length > 2_000 || sensitive.containsMatchIn(content) ||
            parseStatus(content, rejectEmbedded = false) != null || parseCount(content) != null || description.length > 6_000) return null
        // Accept only separate semantic lines in the description of the same verified card.
        // Never lift the first URL or count from a post body or a neighboring card.
        val parts = description.lineSequence().map { it.trim(' ').replace('，', ',') }.filter { it.isNotBlank() }.toList()
        val links = mutableSetOf<Status>()
        for (part in parts) {
            val link = status(part)
            if (link != null) links.add(link) else if (hasStatusHint(part)) return null
        }
        val metrics = parts.mapNotNull { parseCount(it.trim()) }.distinct()
        if (links.size != 1 || metrics.size != 1) return null
        return Record(links.single(), content, metrics.single())
    }

    /** Conflicting records for one ID in one observation remain unverified, not arbitrary winners. */
    fun deduplicate(records: List<Record>): List<Record> =
        records.groupBy { it.status.id }.values.mapNotNull { group -> group.distinct().singleOrNull() }
}
