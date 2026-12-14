package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class XLikeCountTest {
    private fun card(label: String, body: String = "本文") = XPostRecordEvidence.fromCard(
        "com.twitter.android:id/tweet", body, "https://x.com/example/status/12345\n$label"
    )

    @Test fun plainIntegersKeepAllDigits() {
        assertEquals(1_234L, XPostExtractor.parseLikes("１，２３４"))
        assertEquals(9_007_199_254_740_993L, XPostExtractor.parseLikes("9007199254740993"))
        assertEquals(Long.MAX_VALUE, XPostExtractor.parseLikes("9,223,372,036,854,775,807"))
        assertEquals(1_234L, card("1,234 likes")?.likes)
        assertEquals(false, card("いいね：１，２３４")?.likesEstimated)
        assertEquals(1L, card("1 Like")?.likes)
    }

    @Test fun abbreviationsAreEstimatesEvenWhenIntegral() {
        for ((label, value) in mapOf(
            "1.2万件のいいね" to 12_000L, "１．２万 件のいいね" to 12_000L,
            "Likes: 1.001k" to 1_001L, "2 M likes" to 2_000_000L,
            "1B likes" to 1_000_000_000L, "いいね 2.5億" to 250_000_000L
        )) {
            val post = requireNotNull(card(label)) { label }
            assertEquals(value, post.likes)
            assertTrue(post.likesEstimated)
        }
        assertNull(card("1.1B likes"))
    }

    @Test fun neverRepairOrRoundInvalidTokens() {
        for (raw in listOf("1,2K", "12,34", "1,234K", "1,,234", ",123", "12,", "1 234",
            "1.5", "1.0001K", "1e3", "-1", "+2", "1_000", "2K", "1\u200b2", "1\t2",
            "9223372036854775808", "9223372036854775.808K", "9".repeat(300))) {
            assertNull(raw, XPostExtractor.parseLikes(raw))
            assertNull(raw, card("$raw likes"))
            assertNull(raw, card("いいね：$raw"))
        }
    }

    @Test fun requireWholeLabelAndPreserveConflicts() {
        for (label in listOf("1K", "2 views", "3 J’aime", "♡ 4", "dislikes: 5", "6 likes today", "likes: 7x")) {
            assertNull(label, card(label))
        }
        assertNull(card("1K likes", "1.2万件のいいね"))
        assertNull(card("1K likes\n1,2K likes"))
        assertNull(card("1K likes\n1,000 likes"))
        val records = listOfNotNull(card("1K likes"), card("1,000 likes"))
        assertEquals(2, records.size)
        assertTrue(XPostRecordEvidence.deduplicate(records).isEmpty())
    }

    @Test fun renderedLabelCannotFallBackToPartialNumber() {
        val posts = XPostExtractor.parseJson("""[{"likeLabel":"1.2万件のいいね"},
            {"likeLabel":"likes: 12x","likes":"12"},{"likes":"1,234"}]""")
        assertEquals(listOf(12000L, 1234L), posts.map { it.likes })
        assertEquals(listOf(true, false), posts.map { it.likesEstimated })
    }
}
