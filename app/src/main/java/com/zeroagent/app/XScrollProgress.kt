package com.zeroagent.app

/** One instance per query. No UI action is available inside the wait loop. */
internal class XScrollProgress {
    data class Page(val posts: Set<String>, val media: Set<XImageAssociationGuard.Anchor>)

    private val seenPosts = mutableSetOf<String>()
    private val seenMedia = mutableSetOf<String>()

    fun remember(page: Page) {
        seenPosts.addAll(page.posts)
        page.media.mapTo(seenMedia) { it.mediaHash }
    }

    private fun isNew(page: Page, previous: Page): Boolean =
        page.posts.any { it !in seenPosts } || page.media.any { next ->
            next.mediaHash !in seenMedia && previous.media.any { it.postId == next.postId }
        }

    // Missing/unsafe surface stops immediately. An intact header with no cards may be loading.
    suspend fun awaitNext(
        previous: Page,
        active: () -> Boolean,
        pause: suspend (Long) -> Unit,
        read: () -> Page?
    ): Page? {
        if (previous.posts.isEmpty()) return null
        var candidate: Page? = null
        repeat(6) { index ->
            if (!active()) return null
            pause(if (index == 0) 1600L else 400L)
            if (!active()) return null
            val page = read() ?: return null
            if (!active()) return null
            if (page == candidate) return page
            candidate = page.takeIf { isNew(it, previous) }
        }
        return null
    }
}
