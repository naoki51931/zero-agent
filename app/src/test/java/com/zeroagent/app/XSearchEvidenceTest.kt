package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Destination
import com.zeroagent.app.XSearchEvidence.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XSearchEvidenceTest {
    private fun id(value: String) = "com.twitter.android:id/$value"
    private val query = "将棋 初段"
    private val field = Node(resourceId = id("search_query"), editable = true, focused = true, text = query)
    private fun result(text: String) = Node(resourceId = id("search_results_header"), text = text)

    @Test fun unrelatedEditableIsNotSearchAndExplicitUniqueFieldIs() {
        val generic = Node(editable = true, text = query)
        assertNull(XSearchEvidence.searchField(listOf(generic)))
        assertEquals(1, XSearchEvidence.searchField(listOf(generic, field)))
        assertNull(XSearchEvidence.searchField(listOf(field, field)))
    }
    @Test fun foreignResourceAndLoginAndComposerAreBlocked() {
        assertNull(XSearchEvidence.searchField(listOf(field.copy(resourceId = "foreign:id/search_query"))))
        assertNull(XSearchEvidence.searchField(listOf(field, Node(password = true))))
        assertNull(XSearchEvidence.searchField(listOf(field, Node(resourceId = id("dm_composer")))))
    }
    @Test fun navigationIgnoresPostTextAndUsesDedicatedControl() {
        val impostor = Node(clickable = true, description = "Search")
        val typed = Node(resourceId = id("explore_tab"), clickable = true, description = "Search")
        assertNull(XSearchEvidence.searchEntry(listOf(impostor)))
        assertEquals(1, XSearchEvidence.searchEntry(listOf(impostor, typed)))
    }
    @Test fun submitRequiresExactEchoOfTypedQueryAndDedicatedButton() {
        val post = Node(resourceId = id("tweet_button"), clickable = true, text = "Search")
        val submit = Node(resourceId = id("search_submit"), clickable = true, text = "検索")
        assertNull(XSearchEvidence.confirmedInput(listOf(field.copy(text = "old query")), query))
        assertNull(XSearchEvidence.submitButton(listOf(field, post), query))
        assertEquals(2, XSearchEvidence.submitButton(listOf(field, post, submit), query))
    }
    @Test fun fingerprintChangesAndFalseMarkersDoNotConfirmResults() {
        assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(listOf(Node(text = query)), query))
        assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(listOf(Node(text = "「将棋 初段」の検索結果")), query))
        assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(listOf(result("Search results for old query")), query))
        assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(listOf(field, result("検索結果：$query")), query))
    }
    @Test fun trustedHeaderConfirmsOnlyTheRequestedQuery() {
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(result("「将棋 初段」の検索結果")), query))
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(result("Search results for \"$query\"")), query))
        assertEquals(Destination.EMPTY, XSearchEvidence.destination(listOf(result("No results for \"$query\"")), query))
        assertEquals(Destination.UNCONFIRMED,
            XSearchEvidence.destination(listOf(result("Search results for $query"), result("Search results for another query")), query))
    }

    @Test fun restrictionControlsOverrideResultsButPostTextDoesNot() {
        val page = listOf(result("検索結果: $query"), Node(id("tweet"), text = "ログイン CAPTCHA アクセス制限"))
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(page, query))
        for (name in listOf("captcha", "verification_code", "account_locked", "rate_limit_exceeded")) {
            val overlay = Node(id(name))
            assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(page + overlay, query))
            assertNull(XSearchEvidence.confirmedInput(listOf(field, overlay), query))
            assertEquals(Destination.RESULTS, XSearchEvidence.destination(page + overlay.copy(visible = false), query))
        }
    }
}
