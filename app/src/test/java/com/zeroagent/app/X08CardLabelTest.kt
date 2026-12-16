package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class X08CardLabelTest {
    private fun likes(lines: String) = XPostRecordEvidence.fromCard(
        "com.twitter.android:id/tweet_card", "架空の投稿", "https://x.com/sample/status/12345\n$lines"
    )?.likes

    @Test fun invalidSecondCountCannotDisappear() {
        for (label in listOf(
            "9223372036854775808 likes", "いいね：9223372036854775.808K",
            "1,2K likes", "いいね 12,34", "1 234 likes", "いいね：1,234K",
            "1.000 likes", "いいね 1.0001K"
        )) {
            assertNull(label, likes(label))
            assertNull(label, likes("42 likes\n$label"))
            assertNull(label, likes("$label\nいいね：42"))
        }
    }

    @Test fun conflictingLikeInsideCombinedMetricsCannotDisappear() {
        for (label in listOf("7 likes, 9 views", "9 views, likes: 7", "7 いいね、9 表示", "9 表示、いいね：7")) {
            assertNull(label, likes(label))
            assertNull(label, likes("42 likes\n$label"))
            assertNull(label, likes("$label\nいいね：42"))
        }
    }

    @Test fun exactAndScaledCountsSurviveUnrelatedLines() {
        for ((label, value) in listOf(
            "0 likes" to 0L, "いいね：1,234" to 1234L, "1 like" to 1L,
            "1.2万 いいね" to 12000L, "likes: 1.2K" to 1200L, "2M likes" to 2000000L,
            "1B likes" to 1000000000L, "いいね 2.5億" to 250000000L
        )) assertEquals(label, value, likes("9 views\n$label\n$label"))
    }
}
