package com.zeroagent.app

import com.zeroagent.app.XSearchEvidence.Node
import com.zeroagent.app.XResultRecovery.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class XSearchLanguageTest {
    private val query = "星舟 Alpha"
    private fun id(name: String) = "com.twitter.android:id/$name"
    private fun header(text: String) = Node(id("search_results_header"), text = text)
    private val post = Node(id("tweet"), text = "Search results for $query", description = "検索", clickable = true)

    private fun search(japanese: Boolean, vararg results: Node): Outcome = runBlocking {
        val label = if (japanese) "ポストを検索" else "Search\u00a0Posts"
        val entry = Node(id("explore_tab"), description = label, clickable = true)
        val field = Node(hint = label, editable = true, focused = true)
        val button = Node(id("search_submit"), text = label, clickable = true)
        var screen = listOf(post, entry)
        val ready = XSearchNavigation.prepare({ true }, {
            if (XSearchEvidence.searchField(screen) != null) XSearchNavigation.Screen.EDITABLE
            else XSearchNavigation.Screen.OTHER_X
        }, {
            assertEquals(1, XSearchEvidence.searchEntry(screen))
            screen = listOf(post, field)
            true
        }, { error("Unexpected Back") }, {})
        assertEquals(XSearchNavigation.Outcome.READY, ready)
        assertEquals(1, XSearchEvidence.searchField(screen))
        screen = listOf(post, field.copy(text = query), button)
        var clicks = 0
        assertTrue(XSearchEvidence.submit(screen, query, { false }, { error("No IME") }) {
            assertEquals(2, it)
            clicks++
            screen = listOf(post, *results)
            true
        })
        assertEquals(1, clicks)
        XResultRecovery.observe({ true }, {}) {
            XSearchEvidence.observation(screen, query)
        }
    }

    @Test fun englishControls() {
        assertEquals(Outcome.RESULTS, search(false, header("Search results for “$query”")))
    }

    @Test fun headerSpacing() {
        for (text in listOf("検索結果　：　$query", "検索結果 : $query", "「$query」の検索結果",
            "SEARCH  RESULTS\u00a0FOR “$query”", "Search　results matching $query"))
            assertEquals(text, Outcome.RESULTS, search(true, header(text)))
        assertEquals(Outcome.EMPTY, search(true, header("No　results for $query")))
        assertEquals(Outcome.EMPTY, search(true, header("「$query」の検索結果はありません。")))
    }

    @Test fun contradictoryMarkers() {
        val valid = header("検索結果：$query")
        for (other in listOf("Search  results for Beta", "検索結果　：Beta", "No results for $query",
            "検索結果｜Beta", "Resultados Beta"))
            assertEquals(other, Outcome.TIMED_OUT, search(true, valid, header(other)))
    }

    @Test fun noProofFromPostsOrNearMatches() {
        assertEquals(Outcome.TIMED_OUT, search(true))
        for (text in listOf("検索結果：${query}X", "検索結果：星舟　Alpha", "検索結果｜$query",
            "Search results for: $query", "Resultados $query"))
            assertEquals(Outcome.TIMED_OUT, search(true, header(text)))
        assertEquals(Outcome.BLOCKED, search(true, header("検索結果：$query"), Node(password = true)))
    }

    @Test fun noGuessingControlsOrEcho() {
        assertNull(XSearchEvidence.searchField(listOf(Node(hint = "Buscar", editable = true))))
        assertNull(XSearchEvidence.searchEntry(listOf(post, Node(id("search"), text = "Buscar", clickable = true))))
        val field = Node(id("search_query"), editable = true, text = query)
        val button = Node(id("search_submit"), text = "Search", clickable = true)
        val focused = field.copy(focused = true)
        var enters = 0
        for (nodes in listOf(listOf(focused, button, header("検索結果｜Beta")), listOf(focused, button))) {
            assertFalse(XSearchEvidence.submit(nodes, query, { true }, { enters++; false }, { error("Retry") }))
            assertEquals(if (nodes.size == 3) 0 else 1, enters)
        }
        assertNull(XSearchEvidence.submitButton(listOf(field, post), query))
        assertNull(XSearchEvidence.submitButton(listOf(field, button, button), query))
        assertNull(XSearchEvidence.submitButton(listOf(field, button), "星舟　Alpha"))
    }
}
