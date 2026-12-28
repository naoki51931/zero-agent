package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class X07UrlTest {
    private val url = "https://x.com/mock/status/11111"
    private val other = "https://x.com/b/status/22222"
    private val invalid = listOf(
        "http://x.com/b/status/22222", "https://x.com.invalid/b/status/22222",
        "https://b@x.com/b/status/22222", "https://x.com:81/b/status/22222",
        "$other/photo/1", "$other/extra", "https://x.com/sub/b/status/22222",
        "https://x.com/b/%73tatus/22222", "https://x.com/b%2Fstatus%2F22222",
        "https://x.com/b/status/1234", "https://x.com/b/status/" + "2".repeat(26),
        "https://x.com/猫/status/22222", "https://x.com/b/status/２２２２２",
        "https://x.com/b/sta\u200Btus/22222", "$other\u0001",
        "x.com/b/status/22222", "/b/status/22222", "status/22222",
        "引用 $other", "https://x.com/b/status/noid"
    )
    private val embedded = listOf("$url?next=$other", "$url#$other",
        "$url?u=https%3A%2F%2Fx.com%2Fb%2Fstatus%2F22222")
    private val valid = listOf(url, "$url/", "$url?s=20&t=abc#top", "$url#日本語",
        "HTTPS://WWW.X.COM:443/Mock/status/11111", "https://twitter.com/MOCK/status/11111",
        "https://www.twitter.com/mock/status/11111/", "$url?status=22222")
    private fun row(desc: String, body: String = "日本語の本文") =
        XPostRecordEvidence.fromCard("com.twitter.android:id/tweet", body, "$desc\n42 likes")

    @Test fun singleUri() {
        valid.forEach { assertEquals(it, url, XPostRecordEvidence.status(it)?.url) }
        (invalid + embedded).forEach { assertNull(it, XPostRecordEvidence.status(it)) }
    }

    @Test fun cardMatrix() {
        val positives = valid + listOf("$url\n${valid[5]}", "$url\n日本語の説明",
            "$url\nhttps://example.org/news", "$url\nstatus update", "$url\nhttps://example.org/status",
            "$url\nhttps://example.org/status/help", "$url\nhttps://x.com/mock", "$url\nstatus/確認中")
        val negatives = invalid + embedded + (invalid + other + url.replace("mock", "b")).flatMap {
            listOf("$it\n$url", "$url\n$it")
        }
        val rejected = positives.filter { row(it)?.status?.url != url }
        val accepted = negatives.filter { row(it) != null }
        println("positive=${positives.size} falseReject=${rejected.size} negative=${negatives.size} falseAccept=${accepted.size}")
        assertEquals(emptyList<String>(), rejected + accepted)
    }

    @Test fun bodyIsNotIdentity() {
        assertNull(row("", "本文 $other"))
        assertNull(row(url, embedded.first()))
        assertEquals(url, row(url, "本文 $other")?.status?.url)
    }
}
