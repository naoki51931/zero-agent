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

    private fun invalidCandidates(node: Node) = listOf(
        listOf(node.copy(resourceId = "")),
        listOf(node.copy(resourceId = id("fixture_unknown"))),
        listOf(node.copy(resourceId = node.resourceId.replaceBefore(":", "foreign"))),
        listOf(node, node)
    )

    @Test fun invalidIdsAndDuplicatesCannotAuthorizeControlsOrResults() {
        val header = result("検索結果：$query")
        val submit = Node(id("search_submit"), clickable = true, text = "Search")
        for (nodes in invalidCandidates(field.copy(hint = "Search X"))) {
            assertNull(XSearchEvidence.searchField(nodes))
            assertNull(XSearchEvidence.searchField(nodes + field))
            assertNull(XSearchEvidence.submitButton(nodes + submit, query))
            assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(nodes + header, query))
        }
        for (nodes in invalidCandidates(submit.copy(resourceId = id("explore_tab"))))
            assertNull(XSearchEvidence.searchEntry(nodes))
        for (nodes in invalidCandidates(submit))
            assertNull(XSearchEvidence.submitButton(listOf(field) + nodes, query))
        for (nodes in invalidCandidates(header))
            assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(nodes, query))
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(header, header.copy(visible = false)), query))
    }
}
