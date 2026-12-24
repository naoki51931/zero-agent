package com.zeroagent.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ResearchVisionReviewerTest {
    private fun fake(reply: String) = ResearchVisionReviewer { _, _, _, _, _ -> reply }

    @Test fun screenVerdictRequiresOneClearLabel() = runBlocking {
        for (raw in listOf("", "relevantXYZ", "unrelated?", "relevant or unrelated", "uncertain"))
            assertEquals(raw, "screen_uncertain",
                fake(raw).reviewVerdict("key", "model", "goal", "query", "content://fake").first)
        for (label in listOf("relevant", "unrelated"))
            assertEquals("screen_$label",
                fake("$label：架空の説明").reviewVerdict("key", "model", "goal", "query", "content://fake").first)
    }

    private suspend fun extract(raw: String) =
        fake(raw).extractLikes("key", "model", "query", "content://fake")

    @Test fun rejectCoercionsAndForeignIdentity() = runBlocking {
        for (item in listOf(
            """{"text":"別の投稿","likes":9.9}""",
            """{"text":null,"likes":9}""",
            """{"text":"別の投稿","likes":"900"}""",
            """{"text":"別の投稿","likes":999,"id":"22222","url":"https://x.com/fake/status/22222"}"""
        )) assertEquals(item, 0, extract("[$item]").length())
    }

    @Test fun intactUnlinkedEstimateSurvives() = runBlocking {
        val rows = extract("""[{"text":"架空の投稿","likes":42}]""")
        assertEquals(1, rows.length())
        assertEquals(42L, rows.getJSONObject(0).getLong("likes"))
        assertEquals(2, rows.getJSONObject(0).length())
        assertEquals(0, extract("[]").length())
    }

    @Test fun mixedReplyKeepsOnlyIndependentEstimates() = runBlocking {
        val rows = extract("""[
            {"text":"別の投稿","likes":999,"post_id":"22222"},
            {"text":"別の投稿","likes":998,"url":"https://x.com/fake/status/22222"},
            {"text":"架空の候補","likes":3000000000},
            {"text":"別の投稿","likes":100000000001}
        ]""")
        assertEquals(1, rows.length())
        assertEquals("架空の候補", rows.getJSONObject(0).getString("text"))
        assertEquals(3000000000L, rows.getJSONObject(0).getLong("likes"))
    }

    @Test fun malformedEnvelopeDoesNotYieldEstimates() = runBlocking {
        for (raw in listOf("", "[", """[{"text":"架空の投稿","likes":99}][]""", """broken [{"text":"架空の投稿","likes":99}]"""))
            assertEquals(0, runCatching { extract(raw).length() }.getOrDefault(0))
    }
}
