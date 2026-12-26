package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo
import java.security.MessageDigest

/**
 * Conservative collector for public X posts visible in the accessibility tree.
 * Only accepts a post when an explicit status URL and a like-count label coexist.
 * It never reads editable fields, credentials, cookies, or hidden screen content.
 */
object XAccessibilityCollector {
    private val statusPattern = Regex("https?://(?:www\\.)?(?:x\\.com|twitter\\.com)/([^/\\s]+)/status/(\\d+)", RegexOption.IGNORE_CASE)
    private val likesPattern = Regex("(?:^|\\s)([\\d,.]+\\s*[KMB万億]?)\\s*(?:likes?|いいね)(?:\\s|$)", RegexOption.IGNORE_CASE)
    private val likesPrefix = Regex("(?:likes?|いいね)\\s*[:：]?\\s*([\\d,.]+\\s*[KMB万億]?)", RegexOption.IGNORE_CASE)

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

    // Hints can veto ownership, never establish a new post or media identity.
    private val mediaHint = Regex("""(?i)(?:pbs\.twimg\.com/|(?:https?:)?//\S+/media/)""")
    private val quoteHint = Regex("""(?i)quote|引用""")

    private val quoteLabels = setOf("引用ポスト", "引用ツイート", "Quote Tweet", "Quote Post")

    /** Observes media descendants of one identified card; no pixels or network are read. */
    internal fun collectImageAnchors(root: AccessibilityNodeInfo): List<XImageAssociationGuard.Anchor>? {
        if (root.packageName?.toString() != "com.twitter.android") return null
        val output = mutableListOf<XImageAssociationGuard.Anchor>()
        val window = root.windowId
        val records = mutableListOf<XPostRecordEvidence.Record>()
        var seen = 0
        var incomplete = false
        fun box(node: AccessibilityNodeInfo): XImageAssociationGuard.Box {
            val r = android.graphics.Rect().also(node::getBoundsInScreen)
            return XImageAssociationGuard.Box(r.left, r.top, r.right, r.bottom)
        }
        fun walk(node: AccessibilityNodeInfo, depth: Int, post: String?, card: XImageAssociationGuard.Box?, ambiguous: Boolean) {
            if (!node.isVisibleToUser || node.isEditable || node.isPassword) return
            if (++seen > 900 || depth > 24) { incomplete = true; return }
            if (node.packageName?.toString() != "com.twitter.android" || node.windowId != window) {
                incomplete = true
                return
            }
            val description = node.contentDescription?.toString().orEmpty()
            val rawText = node.text?.toString().orEmpty()
            val resource = node.viewIdResourceName.orEmpty()
            val record = XPostRecordEvidence.fromCard(resource, rawText, description)
            if (record != null) records.add(record)
            val activePost = record?.status?.id ?: post
            val activeCard = if (record == null) card else box(node)
            val boundary = record == null && activePost != null &&
                (ambiguous || quoteHint.containsMatchIn(resource.substringAfterLast('/')) ||
                    (description.lineSequence() + rawText.lineSequence()).any {
                        it.trim() in quoteLabels ||
                            XPostRecordEvidence.status(it) != null
                    })
            if (activePost != null && activeCard != null &&
                node.className?.toString()?.contains("Image", true) == true) {
                // Retain every distinct competitor, including vetoes, within the frame budget.
                val hashes = linkedSetOf<String>()
                var mixed = false
                val lines = sequence {
                    yieldAll(description.lineSequence())
                    // Text may add a veto, never establish an image by itself.
                    if (hashes.isNotEmpty()) yieldAll(rawText.lineSequence())
                }
                for (line in lines) {
                    val hash = XImageAssociationGuard.mediaHash(line)
                    if (hash != null) {
                        hashes.add(hash)
                        if (output.size + hashes.size > XImageAssociationGuard.MAX_ANCHORS) {
                            incomplete = true
                            return
                        }
                    } else if (mediaHint.containsMatchIn(line)) mixed = true
                }
                if (hashes.isNotEmpty()) {
                    val region = box(node)
                    for (hash in hashes) {
                        output.add(XImageAssociationGuard.Anchor(activePost, hash, activeCard, region,
                            ownerVerified = !boundary && !mixed && hashes.size == 1))
                    }
                }
            }
            for (index in 0 until node.childCount) {
                if (incomplete) return
                val child = node.getChild(index)
                if (child == null) { incomplete = true; continue }
                try { walk(child, depth + 1, activePost, activeCard, boundary) } finally { child.recycle() }
            }
        }
        walk(root, 0, null, null, false)
        if (incomplete) return null
        val verified = XPostRecordEvidence.deduplicate(records).associateBy { it.status.id }
        val digests = mutableMapOf<String, String>()
        return output.map { anchor ->
            val record = verified[anchor.postId]
            if (record == null) anchor.copy(ownerVerified = false)
            else anchor.copy(ownerDigest = digests.getOrPut(anchor.postId) {
                // Canonical URL includes author and ID. Likes may change between observations.
                val identity = record.status.url + '\u0000' + record.content
                MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            })
        }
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
