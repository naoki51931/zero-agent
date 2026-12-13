package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XPostRecordEvidenceTest {
    private val card = "com.twitter.android:id/tweet_card"
    private val url = "https://twitter.com/Example/status/123456789?s=20"
    private val body = "将棋の読み筋を比べた。"
    private fun record(url: String = this.url, likes: String = "1.2万 いいね") =
        XPostRecordEvidence.fromCard(card, body, "$url\n$likes")

    @Test fun canonicalizesIdentityAndPreservesExplicitContentAndCount() {
        val row = record()
        assertEquals("123456789", row?.status?.id)
        assertEquals("example", row?.status?.author)
        assertEquals("https://x.com/example/status/123456789", row?.status?.url)
        assertEquals(body, row?.content)
        assertEquals(12_000L, row?.likes)
        assertEquals(0L, record(likes = "0 likes")?.likes)
    }

    @Test fun externalMalformedAndCredentialUrlsAreRejected() {
        assertNull(record("https://x.com.example.org/eve/status/123456789"))
        assertNull(record("https://x.com@evil.example/eve/status/123456789"))
        assertNull(record("https://x.com/example/status/123456789/photo/1"))
        assertNull(record("http://x.com/example/status/123456789"))
    }

    @Test fun missingOrUntrustedFieldsAreNeverInferred() {
        assertNull(record(likes = "1,2 likes"))
        assertNull(record(likes = "42"))
        assertNull(XPostRecordEvidence.fromCard(card, "", "$url\n42 likes"))
        assertNull(XPostRecordEvidence.fromCard("com.twitter.android:id/arbitrary_text", body, "$url\n42 likes"))
        assertNull(XPostRecordEvidence.fromCard(card, "password is abc", "$url\n42 likes"))
    }

    @Test fun ambiguousCardMetadataDoesNotMixPostsOrCounts() {
        assertNull(XPostRecordEvidence.fromCard(card, body, "$url\n42 likes\n43 likes"))
        assertNull(XPostRecordEvidence.fromCard(card, body, "$url\nhttps://x.com/someone/status/987654321\n42 likes"))
    }

    @Test fun duplicatesCollapseAcrossUrlVariantsAndConflictsAreOmitted() {
        val a = requireNotNull(record())
        val b = requireNotNull(record("https://x.com/example/status/123456789"))
        val conflicting = requireNotNull(record(likes = "99 likes"))
        assertEquals(listOf(a), XPostRecordEvidence.deduplicate(listOf(a, b)))
        assertEquals(emptyList<XPostRecordEvidence.Record>(), XPostRecordEvidence.deduplicate(listOf(a, b, conflicting)))
    }
}
