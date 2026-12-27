package com.zeroagent.app

import com.zeroagent.app.XResultTree.Meta
import com.zeroagent.app.XSearchEvidence.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class XResultTreeTest {
    private val prefix = "com.twitter.android:id/"
    private val root = Meta(-1, "com.twitter.android", 7, "", "android.widget.FrameLayout", 3,
        visible = true, editable = false, focused = false, password = false, clickable = false, scrollable = true)
    private val leaf = root.copy(parent = 0, children = 0, scrollable = false, type = "android.widget.TextView")
    private val field = leaf.copy(id = prefix + "search_query", type = "android.widget.EditText", editable = true)
    private val header = leaf.copy(id = prefix + "search_results_header")
    private val card = leaf.copy(id = prefix + "tweet_card")
    private val tree = listOf(root, field, header, card)

    private fun reject(nodes: List<Meta>) {
        assertNull(XResultTree.read(nodes, "Alpha", true, nodes::get) { error("unexpected label read") })
    }

    @Test fun knownFieldsAreMetadataOnlyInBothLanguages() {
        for (id in listOf("search_query", "search_src_text", "search_query_input", "search_edit_text", "search_input")) {
            val nodes = listOf(root, field.copy(id = prefix + id), header, card)
            for ((query, title) in listOf("Alpha" to "Search results for Alpha", "将棋 初段" to "「将棋 初段」の検索結果")) {
                val result = checkNotNull(XResultTree.read(nodes, query, true, nodes::get) {
                    check(it != 1)
                    (if (it == 2) title else "") to ""
                })
                assertEquals(Destination.RESULTS, result.destination)
                assertFalse(result.labels.containsKey(1))
                assertEquals(prefix + id, result.surface.fieldId)
            }
        }
    }

    @Test fun noFieldAndHiddenContentNeedNoAdditionalLabels() {
        val nodes = listOf(root, header, leaf.copy(visible = false), card)
        val snapshot = XResultTree.read(nodes, "Alpha", false, nodes::get) {
            check(it == 1)
            "Search results for Alpha" to ""
        }
        assertEquals(Destination.RESULTS, snapshot?.destination)
    }

    @Test fun ambiguousOrUnsafeFieldFailsBeforeAnyGetter() {
        for (bad in listOf(field.copy(owner = "other"), field.copy(window = 8), field.copy(focused = true),
            field.copy(password = true), field.copy(visible = false), field.copy(id = ""),
            field.copy(id = "foreign:id/search_query"), field.copy(id = prefix + "unknown"),
            field.copy(editable = false), field.copy(type = "android.widget.TextView"),
            field.copy(parent = 3), field.copy(children = 1), field.copy(scrollable = true))) {
            reject(listOf(root, bad, header, card))
        }
        reject(listOf(root, field, header, field))
        reject(listOf(root, field, card, header))
        reject(listOf(root, field, header, header))
        reject(listOf(root, field, card, card))
        reject(listOf(root.copy(id = card.id), field, header, card))
    }

    @Test fun destinationRejectsAmbiguousFieldMetadataWithoutUsingItsValue() {
        val title = XSearchEvidence.Node(resourceId = header.id, text = "検索結果：将棋")
        val input = XSearchEvidence.Node(resourceId = field.id, editable = true)
        fun destination(vararg fields: XSearchEvidence.Node) =
            XSearchEvidence.destination(listOf(title) + fields, "将棋")
        assertEquals(Destination.RESULTS, destination(input))
        assertEquals(Destination.UNCONFIRMED, destination(input, input))
        assertEquals(Destination.UNCONFIRMED, destination(input.copy(visible = false)))
        assertEquals(Destination.UNCONFIRMED, destination(input.copy(editable = false)))
        assertEquals(Destination.UNCONFIRMED, destination(input.copy(resourceId = "", hint = "Search X")))
    }

    @Test fun blockedSiblingOrForeignCardPreventsHeaderRead() {
        for (id in listOf("login_button", "password", "tweet_composer", "dm_composer", "search_submit")) {
            reject(listOf(root, field, header, leaf.copy(id = prefix + id)))
        }
        reject(listOf(root, field, header, card.copy(window = 8)))
        reject(listOf(root, field, header, card.copy(owner = "other")))
    }

    @Test fun wrongQueryEmptyAndConflictsNeverReadCards() {
        for ((title, description) in listOf("Search results for Beta" to "", "No results for Alpha" to "",
            "Search results for Alpha" to "Search results for Beta")) {
            val result = XResultTree.read(tree, "Alpha", true, tree::get) {
                check(it == 2)
                title to description
            }
            assertFalse(result?.destination == Destination.RESULTS)
        }
    }

    @Test fun changesDuringReadDiscardSnapshot() {
        for (changed in listOf(field.copy(focused = true), field.copy(type = "other"),
            field.copy(children = 1), field.copy(window = 8), field.copy(editable = false))) {
            var read = false
            val snapshot = XResultTree.read(tree, "Alpha", true, { if (it == 1 && read) changed else tree[it] }) {
                check(it != 1)
                read = true
                "Search results for Alpha" to ""
            }
            assertNull(snapshot)
        }
    }

    @Test fun cardTurningIntoAnInputIsNeverRead() {
        assertNull(XResultTree.read(tree, "Alpha", true, { if (it == 3) field else tree[it] }) {
            check(it != 1 && it != 3)
            "Search results for Alpha" to ""
        })
    }
}
