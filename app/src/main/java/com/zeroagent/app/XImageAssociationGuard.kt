package com.zeroagent.app

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** An association describes a local screenshot region, not the pixels, image contents or OCR. */
internal object XImageAssociationGuard {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun isValid() = left >= 0 && top >= 0 && right > left && bottom > top
        fun contains(other: Box) = isValid() && other.isValid() && other.left >= left &&
            other.top >= top && other.right <= right && other.bottom <= bottom
        fun overlaps(other: Box) = left < other.right && right > other.left && top < other.bottom && bottom > other.top
    }
    const val MAX_ANCHORS = 32
    data class Anchor(
        val postId: String, val mediaHash: String, val card: Box, val media: Box,
        val ownerVerified: Boolean = true,
        private val ownerDigest: String? = null
    )
    data class Frame(val windowId: Int, val rotation: Int, val viewport: Box, val anchors: List<Anchor>)

    fun mediaHash(raw: String): String? = runCatching {
        val uri = URI(raw.trim())
        if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.host?.lowercase(Locale.ROOT) != "pbs.twimg.com" ||
            uri.userInfo != null || (uri.port != -1 && uri.port != 443)) return null
        val m = Regex("^/media/([A-Za-z0-9_-]{8,120})(?:\\.(?:png|jpg|jpeg|webp))?$", RegexOption.IGNORE_CASE)
            .matchEntire(uri.rawPath ?: return null) ?: return null
        MessageDigest.getInstance("SHA-256").digest(m.groupValues[1].toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }.getOrNull()

    fun associate(before: Frame?, after: Frame?, width: Int, height: Int): List<Anchor> {
        if (before == null || after == null || before.windowId < 0 || before.windowId != after.windowId ||
            before.rotation !in 0..3 || before.rotation != after.rotation || before.viewport != after.viewport ||
            !Box(0, 0, width, height).contains(before.viewport)) return emptyList()
        // A new/missing card is evidence of potential scrolling or UI modifications during capture.
        if (before.anchors != after.anchors || before.anchors.size > MAX_ANCHORS) return emptyList()
        val postHashes = before.anchors.groupingBy { it.mediaHash }.eachCount()
        return before.anchors.filter { candidate ->
            // Uncertain regions still count for frame equality, duplicates and overlap.
            candidate.ownerVerified && candidate.postId.matches(Regex("[0-9]{5,25}")) &&
                candidate.mediaHash.matches(Regex("[0-9a-f]{64}")) && postHashes[candidate.mediaHash] == 1 &&
                before.viewport.contains(candidate.card) && candidate.card.contains(candidate.media) &&
                before.anchors.none { it !== candidate && it.media.overlaps(candidate.media) }
        }.map { it.copy(ownerDigest = null) } // Frame evidence never leaves association.
    }
}
