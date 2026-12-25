package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class XSearchHandoffTest {
    private val query = "SECRET https://example.invalid"
    private val field = XSearchEvidence.Node("com.twitter.android:id/search_src_text",
        text = query, editable = true, focused = true)

    @Test fun uncertainSubmissionLeavesOnlyManualInstructions() {
        val run = XSearchHandoff()
        val ui = listOf(field)
        val destination = XSearchEvidence.destination(ui, query)
        var requests = 0
        val fakeSubmit = { requests++; false }
        assertFalse(run.confirm(destination, fakeSubmit))
        assertFalse(run.confirm(destination, fakeSubmit))
        assertEquals(1, requests)
        val panel = run.finalText("error $query") { error("must omit path") }
        for (part in listOf("検索確定", "停止", "X公式アプリ", "検索欄と結果", "本人のみ",
            "送信済み・不明なら再検索しない", "未送信で認証不要", "Xアプリで市場調査（閲覧のみ）")) {
            assertTrue(part, panel.contains(part))
        }
        assertFalse(panel.contains("SECRET") || panel.contains("https") || panel.contains("error"))
    }

    @Test fun previousResultsAreNeverSubmitted() {
        for (surface in listOf(XSearchEvidence.Destination.RESULTS, XSearchEvidence.Destination.EMPTY)) {
            val run = XSearchHandoff()
            assertFalse(run.confirm(surface) { error("old surface") })
            assertTrue(run.finalText("") { "" }.contains("停止"))
        }
    }

    @Test fun blockedFieldDoesNotAuthorizeInputAndAcceptedSearchKeepsSummary() {
        val auth = listOf(field, XSearchEvidence.Node(password = true))
        assertNull(XSearchEvidence.confirmedInput(auth, query))
        val run = XSearchHandoff()
        assertTrue(run.confirm(XSearchEvidence.Destination.UNCONFIRMED) { true })
        assertEquals("集計\n診断ログ: local", run.finalText("集計") { "local" })
    }
}
