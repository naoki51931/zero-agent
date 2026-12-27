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

    internal data class Results(
        val surface: XResultTree.Surface,
        val page: XScrollProgress.Page,
        val labels: List<XSearchEvidence.Node>,
        val records: List<XPostRecordEvidence.Record>,
        val anchors: List<XImageAssociationGuard.Anchor>,
        val viewport: XImageAssociationGuard.Box
    )

    private fun AccessibilityNodeInfo.meta(parent: Int) = XResultTree.Meta(
        parent, packageName?.toString().orEmpty(), windowId, viewIdResourceName.orEmpty(),
        className?.toString().orEmpty(), childCount, isVisibleToUser, isEditable, isFocused || isAccessibilityFocused,
        isPassword, isClickable, isScrollable
    )

    private fun AccessibilityNodeInfo.box(): XImageAssociationGuard.Box {
        val r = android.graphics.Rect().also(::getBoundsInScreen)
        return XImageAssociationGuard.Box(r.left, r.top, r.right, r.bottom)
    }

    /** Own child handles until the read finishes. Never descend through an input. */
    private class Tree {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val shape = mutableListOf<XResultTree.Meta>()
        val scrollTargets = mutableListOf<Int>()

        fun visit(node: AccessibilityNodeInfo, parent: Int = -1, depth: Int = 0): Boolean {
            val i = nodes.size
            nodes.add(node)
            if (depth > 24 || i >= 900) return false
            val meta = node.meta(parent)
            shape.add(meta)
            if (!meta.visible || meta.editable || meta.password || XSearchEvidence.isSearchFieldId(meta.id))
                return true
            for (index in 0 until meta.children) {
                if (!visit(node.getChild(index) ?: return false, i, depth + 1)) return false
            }
            if (meta.scrollable) scrollTargets.add(i)
            return true
        }

        fun releaseChildren() {
            for (i in 1 until nodes.size) nodes[i].recycle()
        }

        fun current(i: Int) = nodes[i].meta(shape[i].parent)
    }

    private fun <T> readTree(
        root: AccessibilityNodeInfo, query: String, full: Boolean, expected: XResultTree.Surface? = null,
        consume: (Tree, XResultTree.Snapshot) -> T?
    ): T? {
        val tree = Tree()
        val check = Tree()
        try {
            if (expected != null && root.windowId != expected.window) return null
            if (!tree.visit(root)) return null
            val snapshot = XResultTree.read(tree.shape, query, full, tree::current) { i ->
                val node = tree.nodes[i]
                node.text?.toString().orEmpty() to node.contentDescription?.toString().orEmpty()
            } ?: return null
            if (!check.visit(root) || check.shape != tree.shape) return null
            for (i in snapshot.labels.keys) {
                val marker = snapshot.labels.getValue(i)
                if (!XSearchEvidence.isResultMarker(marker)) continue
                val node = check.nodes[i]
                if (check.current(i) != check.shape[i] || node.text?.toString().orEmpty() != marker.text ||
                    node.contentDescription?.toString().orEmpty() != marker.description) return null
            }
            if (tree.shape.indices.any { check.current(it) != tree.shape[it] }) return null
            return consume(tree, snapshot)
        } finally {
            check.releaseChildren()
            tree.releaseChildren()
        }
    }

    internal fun observe(root: AccessibilityNodeInfo, query: String): XResultTree.Snapshot? =
        readTree(root, query, false) { _, snapshot -> snapshot }

    internal fun scrollPage(
        root: AccessibilityNodeInfo, query: String, expected: XResultTree.Surface? = null
    ): Results? = readTree(root, query, true, expected) { tree, snapshot ->
        if (snapshot.destination != XSearchEvidence.Destination.RESULTS ||
            (expected != null && snapshot.surface != expected)) return@readTree null
        val labels = snapshot.labels
        val cards = labels.mapNotNull { (i, node) ->
            XPostRecordEvidence.fromCard(node.resourceId, node.text, node.description)?.let { i to it }
        }.toMap()
        val records = collectVerified(cards)
        val posts = records.map { it.status.id }.toSet()
        val anchors = collectImageAnchors(tree, labels, cards) ?: return@readTree null
        val viewport = root.box()
        val media = anchors.filter { a ->
            a.postId in posts && viewport.contains(a.card) && a.card.contains(a.media) &&
                anchors.none { it !== a && (it.mediaHash == a.mediaHash || it.media.overlaps(a.media)) }
        }
        val candidates = tree.shape.indices.mapNotNull { labels[it] }
            .filter { it.text.isNotEmpty() || it.description.isNotEmpty() }.take(180)
        val identities = records.associate { it.status.id to (it.status.url to it.content) }
        Results(snapshot.surface, XScrollProgress.Page(posts, media.toSet(), identities),
            candidates, records, anchors, viewport)
    }

    // Revalidate the query and field on the very root used for the action.
    internal fun scroll(root: AccessibilityNodeInfo, query: String, expected: XResultTree.Surface): Boolean =
        readTree(root, query, false, expected) { tree, snapshot ->
            if (snapshot.destination != XSearchEvidence.Destination.RESULTS || snapshot.surface != expected)
                return@readTree false
            val i = tree.scrollTargets.firstOrNull() ?: return@readTree false
            tree.current(i) == tree.shape[i] &&
                tree.nodes[i].performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        } == true

    private fun collectVerified(cards: Map<Int, XPostRecordEvidence.Record>) =
        XPostRecordEvidence.deduplicate(cards.values.toList())

    /** Follow the captured parent links, never a second live traversal for media labels. */
    private fun collectImageAnchors(
        tree: Tree, labels: Map<Int, XSearchEvidence.Node>, cards: Map<Int, XPostRecordEvidence.Record>
    ): List<XImageAssociationGuard.Anchor>? {
        val output = mutableListOf<XImageAssociationGuard.Anchor>()
        for ((i, node) in labels) {
            if (!tree.shape[i].type.contains("Image", true)) continue
            var parent = i
            while (parent >= 0 && parent !in cards) parent = tree.shape[parent].parent
            val record = cards[parent] ?: continue
            val hash = node.description.lineSequence().mapNotNull(XImageAssociationGuard::mediaHash)
                .distinct().singleOrNull() ?: continue
            output.add(XImageAssociationGuard.Anchor(record.status.id, hash, tree.nodes[parent].box(), tree.nodes[i].box()))
            if (output.size > 32) return null
        }
        return output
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
