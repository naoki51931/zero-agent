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
        for (nodes in invalidCandidates(header).filter { it.size == 1 })
            assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(nodes, query))
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(header, header.copy(visible = false)), query))
    }

    private val ime = field.copy(imeEnter = true)
    private val button = Node(id("search_submit"), clickable = true, text = "検索")
    private val header = result("検索結果：$query")

    private fun checkSubmit(
        nodes: List<Node>, expected: List<Pair<Int, XSearchEvidence.Submit>> = emptyList(),
        api: Int = 30, activeInX: Boolean = true, response: Boolean? = true
    ) {
        val calls = mutableListOf<Pair<Int, XSearchEvidence.Submit>>()
        val accepted = XSearchEvidence.submitOnce(nodes, query, api, { activeInX }) { index, action ->
            calls += index to action
            response
        }
        assertEquals(expected, calls)
        assertEquals(expected.isNotEmpty() && response == true, accepted)
    }

    @Test fun imeAndDedicatedButtonRemainSingleShot() {
        val enter = listOf(0 to XSearchEvidence.Submit.IME)
        val click = listOf(1 to XSearchEvidence.Submit.BUTTON)
        checkSubmit(listOf(ime), enter)
        checkSubmit(listOf(ime, button), enter)
        checkSubmit(listOf(ime, button), click, api = 29)
        checkSubmit(listOf(field, button), click)
        checkSubmit(listOf(ime.copy(focused = false), button), click)
        for (response in listOf(false, null)) {
            checkSubmit(listOf(ime, button), enter, response = response)
            checkSubmit(listOf(field, button), click, response = response)
        }
    }

    @Test fun invalidControlsAndStaleSessionsNeverDispatch() {
        for (bad in invalidCandidates(ime)) checkSubmit(bad + button)
        for (bad in invalidCandidates(button)) checkSubmit(listOf(ime) + bad)
        checkSubmit(listOf(ime), api = 29)
        checkSubmit(listOf(field))
        checkSubmit(listOf(ime.copy(focused = false)))
        checkSubmit(listOf(ime.copy(fromX = false), button))
        checkSubmit(listOf(ime, button.copy(fromX = false)))
        checkSubmit(listOf(ime.copy(text = "別語"), button))
        checkSubmit(listOf(ime, button), activeInX = false)
        for (block in listOf(Node(password = true), Node(id("login_button")), header,
            result("No results for old"), result("不明"), header.copy(resourceId = ""))) {
            checkSubmit(listOf(ime, button, block))
        }
    }

    @Test fun repeatedHeadersMustAllProveTheSameDestination() {
        assertEquals(true, XSearchEvidence.isSearchGuardId(header.resourceId))
        assertEquals(true, XSearchEvidence.isSearchGuardId(id("login_button")))
        assertEquals(false, XSearchEvidence.isSearchGuardId("other:id/search_results_header"))
        val empty = result("No results for $query")
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(header, header), query))
        assertEquals(Destination.RESULTS, XSearchEvidence.destination(listOf(header, result("Search results for $query")), query))
        assertEquals(Destination.EMPTY, XSearchEvidence.destination(listOf(empty, empty), query))
        for (bad in listOf(empty, result(""), result("不明"), result("検索結果：別語"),
            header.copy(description = "不明"), header.copy(fromX = false),
            header.copy(resourceId = ""), header.copy(resourceId = id("fixture_unknown")),
            header.copy(resourceId = "foreign:id/search_results_header"))) {
            assertEquals(Destination.UNCONFIRMED, XSearchEvidence.destination(listOf(header, bad), query))
        }
    }
}
