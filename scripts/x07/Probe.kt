package com.zeroagent.app

import android.view.accessibility.AccessibilityNodeInfo as Node
import java.nio.file.Files

fun main() {
    storageProbe()
    val dir = Files.createTempDirectory("x07").toFile()
    try {
        val memory = PopularPostMemory(android.content.Context(dir))
        val media = Node(contentDescription = "https://pbs.twimg.com/media/Fake00001.jpg", className = "ImageView")
        val url = "https://x.com/mock/status/11111"
        fun card(desc: String, body: String = "架空の本文") =
            Node("com.twitter.android:id/tweet", body, desc, children = listOf(media))
        val good = card("$url\n42 likes")
        val mixed = card("$url\nhttp://x.com/b/status/22222\n42 likes")
        val split = Node(children = listOf(card(url), card("42 likes", "隣")))
        val nested = Node(good.viewIdResourceName, good.text, good.contentDescription, children = listOf(mixed))
        val broken = Node(good.viewIdResourceName, good.text, good.contentDescription, children = listOf(card("http://x.com/b/status/22222\n42 likes")))
        for ((label, root) in listOf("mixed" to mixed, "split" to split, "good" to good, "repeat" to good, "nested" to nested, "broken" to broken)) {
            val rows = XAccessibilityCollector.collectVerified(root)
            val anchors = requireNotNull(XAccessibilityCollector.collectImageAnchors(root))
            val frame = XImageAssociationGuard.Frame(1, 0, XImageAssociationGuard.Box(0, 0, 100, 100), anchors)
            val accepted = XImageAssociationGuard.associate(frame, frame, 100, 100)
            val write = memory.saveVerified(rows)
            println("$label rows=${rows.size} anchors=${anchors.size} $write")
            if (System.getenv("BASELINE") == null) {
                check(rows.size == if (label in listOf("mixed", "split")) 0 else 1)
                check(accepted.map { it.postId } == if (label in listOf("good", "repeat")) listOf("11111") else emptyList())
                check(write == PopularPostMemory.VerifiedWrite(if (label == "good") 1 else 0))
            }
        }
    } finally { dir.deleteRecursively() }
}
