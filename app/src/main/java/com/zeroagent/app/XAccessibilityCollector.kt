package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Conservative collector for public X posts visible in the accessibility tree.
 * Only accepts a post when an explicit status URL and a like-count label coexist.
 * It never reads editable fields, credentials, cookies, or hidden screen content.
 */
object XAccessibilityCollector {
    private val statusPattern = Regex("https?://(?:www\\.)?(?:x\\.com|twitter\\.com)/([^/\\s]+)/status/(\\d+)", RegexOption.IGNORE_CASE)
    private val likesPattern = Regex("(?:^|\\s)([\\d,.]+\\s*[KMB万億]?)\\s*(?:likes?|いいね)(?:\\s|$)", RegexOption.IGNORE_CASE)
    private val likesPrefix = Regex("(?:likes?|いいね)\\s*[:：]?\\s*([\\d,.]+\\s*[KMB万億]?)", RegexOption.IGNORE_CASE)

    /** Reject unsafe trees before reading any labels. Read only result markers until query confirmation. */
    internal fun scrollPage(root: AccessibilityNodeInfo, query: String): XScrollProgress.Page? {
        val headers = mutableListOf<AccessibilityNodeInfo>()
        var visited = 0
        fun inspect(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (++visited > 900 || depth > 24) return false
            if (!node.isVisibleToUser) return true
            if (node.packageName?.toString() != "com.twitter.android" || node.isEditable || node.isPassword)
                return false
            val marker = XSearchEvidence.Node(resourceId = node.viewIdResourceName.orEmpty())
            if (XSearchEvidence.isBlocked(listOf(marker))) return false
            if (XSearchEvidence.isResultMarker(marker)) headers.add(AccessibilityNodeInfo.obtain(node))
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: return false
                try { if (!inspect(child, depth + 1)) return false } finally { child.recycle() }
            }
            return true
        }

        try {
            if (!inspect(root, 0)) return null
            val markers = headers.map {
                XSearchEvidence.Node(resourceId = it.viewIdResourceName.orEmpty(),
                    text = it.text?.toString().orEmpty(), description = it.contentDescription?.toString().orEmpty())
            }
            if (XSearchEvidence.destination(markers, query) != XSearchEvidence.Destination.RESULTS) return null
            val posts = collectVerified(root).map { it.status.id }.toSet()
            val anchors = collectImageAnchors(root) ?: return null
            val bounds = android.graphics.Rect().also(root::getBoundsInScreen)
            val viewport = XImageAssociationGuard.Box(bounds.left, bounds.top, bounds.right, bounds.bottom)
            val media = anchors.filter { a ->
                a.postId in posts && viewport.contains(a.card) && a.card.contains(a.media) &&
                    anchors.none { it !== a && (it.mediaHash == a.mediaHash || it.media.overlaps(a.media)) }
            }
            return XScrollProgress.Page(posts, media.toSet())
        } finally {
            headers.forEach { it.recycle() }
        }
    }

    /** Structured records require a trusted visible card, not flattened neighboring labels. */
    internal fun collectVerified(root: AccessibilityNodeInfo): List<XPostRecordEvidence.Record> {
        if (root.packageName?.toString() != "com.twitter.android") return emptyList()
        val records = mutableListOf<XPostRecordEvidence.Record>()
        var examined = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 24 || examined++ >= 900 || !node.isVisibleToUser || node.isPassword || node.isEditable) return
            XPostRecordEvidence.fromCard(
                node.viewIdResourceName.orEmpty(),
                node.text?.toString().orEmpty(),
                node.contentDescription?.toString().orEmpty()
            )?.let(records::add)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { walk(child, depth + 1) } finally { child.recycle() }
            }
        }
        walk(root, 0)
        return XPostRecordEvidence.deduplicate(records)
    }

    /** Observes media descendants of one identified card; no pixels or network are read. */
    internal fun collectImageAnchors(root: AccessibilityNodeInfo): List<XImageAssociationGuard.Anchor>? {
        if (root.packageName?.toString() != "com.twitter.android") return null
        val output = mutableListOf<XImageAssociationGuard.Anchor>()
        var seen = 0
        var incomplete = false
        fun box(node: AccessibilityNodeInfo): XImageAssociationGuard.Box {
            val r = android.graphics.Rect().also(node::getBoundsInScreen)
            return XImageAssociationGuard.Box(r.left, r.top, r.right, r.bottom)
        }
        fun walk(node: AccessibilityNodeInfo, depth: Int, post: String?, card: XImageAssociationGuard.Box?) {
            if (!node.isVisibleToUser || node.isEditable || node.isPassword) return
            if (++seen > 900 || depth > 24) { incomplete = true; return }
            val description = node.contentDescription?.toString().orEmpty()
            val rawText = node.text?.toString().orEmpty()
            val resource = node.viewIdResourceName.orEmpty()
            val record = XPostRecordEvidence.fromCard(resource, rawText, description)
            val activePost = record?.status?.id ?: post
            val activeCard = if (record == null) card else box(node)
            if (activePost != null && activeCard != null && node.className?.toString()?.contains("Image", true) == true) {
                val hashes = description.lineSequence()
                    .mapNotNull(XImageAssociationGuard::mediaHash).distinct().toList()
                if (hashes.size == 1) output.add(XImageAssociationGuard.Anchor(activePost, hashes.single(), activeCard, box(node)))
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index)
                if (child == null) { incomplete = true; continue }
                try { walk(child, depth + 1, activePost, activeCard) } finally { child.recycle() }
            }
        }
        walk(root, 0, null, null)
        return if (incomplete || output.size > 32) null else output
    }

    fun collect(root: AccessibilityNodeInfo): List<PopularPostMemory.Post> {
        val output = linkedMapOf<String, PopularPostMemory.Post>()
        var examined = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 24 || examined++ > 900 || !node.isVisibleToUser || node.isPassword) return
            val text = if (node.isEditable) "" else node.text?.toString().orEmpty()
            val description = if (node.isEditable) "" else node.contentDescription?.toString().orEmpty()
            val own = (text + " " + description).take(3000)
            // Do not combine labels from unrelated cards: require URL and count in the same node.
            val status = statusPattern.find(own)
            val count = likesPattern.find(own)?.groupValues?.get(1)
                ?: likesPrefix.find(own)?.groupValues?.get(1)
            if (status != null && count != null) {
                val likes = XPostExtractor.parseLikes(count)
                if (likes != null) {
                    val id = status.groupValues[2]
                    val url = "https://x.com/" + status.groupValues[1] + "/status/" + id
                    output[id] = PopularPostMemory.Post(id, url, status.groupValues[1], "", likes)
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { walk(child, depth + 1) } finally { child.recycle() }
            }
        }
        walk(root, 0)
        return output.values.toList()
    }
}
