package com.zeroagent.app

/** One instance per query. No UI action is available inside the wait loop. */
internal class XScrollProgress {
    data class Page(
        val posts: Set<String>,
        val media: Set<XImageAssociationGuard.Anchor>,
        // In-memory only. Likes are volatile and cannot establish a new card.
        val cards: Map<String, Pair<String, String>> = emptyMap(),
        val rotation: Int = 0
    ) {
        fun sameCards(other: Page) = rotation == other.rotation && posts == other.posts && cards == other.cards

        // A media-only advance loses its sole evidence if the anchor changes during capture.
        fun matchesCapture(other: Page, mediaOnly: Boolean) =
            sameCards(other) && (!mediaOnly || media == other.media)
    }

    private val seenPosts = mutableSetOf<String>()
    private val seenCards = mutableMapOf<String, Pair<String, String>>()
    private val seenMedia = mutableSetOf<String>()

    fun remember(page: Page) {
        seenPosts.addAll(page.posts)
        seenCards.putAll(page.cards)
        page.media.mapTo(seenMedia) { it.mediaHash }
    }

    fun hasNewPost(page: Page) = page.posts.any { it !in seenPosts }

    private fun isNew(page: Page, previous: Page): Boolean =
        hasNewPost(page) || page.media.any { next ->
            next.mediaHash !in seenMedia && previous.media.any { it.postId == next.postId }
        }

    // Missing/unsafe surface stops immediately. An intact header with no cards may be loading.
    suspend fun awaitNext(
        previous: Page,
        active: () -> Boolean,
        pause: suspend (Long) -> Unit,
        read: () -> Page?,
        now: () -> Long,
        start: Long = now()
    ): Page? {
        if (previous.posts.isEmpty() || start < 0) return null
        var last = 0L
        fun elapsed(): Long? {
            val tick = now()
            if (tick < start) return null
            val delta = tick - start
            if (delta !in last..3600L) return null
            last = delta
            return delta
        }

        var candidate: Page? = null
        repeat(7) { index ->
            if (!active()) return null
            // Keep the first five slots. Reserve 200 ms for one late confirmation
            // and 50 ms for scheduler jitter / tree reads, inside the original budget.
            val lateProbe = index == 5 && candidate == null
            val target = when {
                index < 5 -> 1600L + 400L * index
                lateProbe -> 3350L
                else -> 3550L
            }
            val due = if (candidate != null) maxOf(target, last + 200L) else target
            val remaining = due - (elapsed() ?: return null)
            if (due > 3600L || remaining <= 0L) return null
            pause(remaining)
            if (!active() || (elapsed() ?: return null) < due) return null
            val page = read() ?: return null
            if (!active() || elapsed() == null || page.rotation != previous.rotation) return null
            if (page.cards.any { (id, card) -> seenCards[id]?.let { it != card } == true }) return null
            seenCards.putAll(page.cards)
            if (page == candidate) return page
            candidate = page.takeIf { isNew(it, previous) }
            if (index == 5 && (!lateProbe || candidate == null)) return null
        }
        return null
    }
}
