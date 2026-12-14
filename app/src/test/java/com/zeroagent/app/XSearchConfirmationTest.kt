package com.zeroagent.app

import com.zeroagent.app.XSearchConfirmation.Outcome
import com.zeroagent.app.XSearchConfirmation.Screen
import com.zeroagent.app.XSearchConfirmation.Window
import com.zeroagent.app.XSearchEvidence.Node
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class XSearchConfirmationTest {
    private val query = "Go  囲碁"
    private val window = Window("com.twitter.android", 7)
    private val prefix = "com.twitter.android:id/"
    private val field = Node(prefix + "search_query", text = query, editable = true, focused = true)
    private val button = Node(prefix + "search_submit", text = "検索", clickable = true)
    private fun screen(vararg nodes: Node) =
        Screen(window, window, nodes.toList(), nodes.indices.toList(), nodes.map { true })
    private val valid = screen(field, button)

    @Test fun reobserveAndRejectChangedOrIncompleteEvidence() {
        val foreign = Window("other", 7)
        for (next in listOf(null, valid.copy(event = null), valid.copy(event = foreign),
            valid.copy(event = window.copy(id = 8)), valid.copy(window = foreign, event = foreign),
            valid.copy(window = window.copy(id = 8), event = window.copy(id = 8)),
            valid.copy(identities = listOf(0, 2)), valid.copy(identities = listOf(3, 1)),
            valid.copy(enabled = listOf(false, true)), valid.copy(enabled = listOf(true, false)),
            screen(field.copy(focused = false), button), screen(field.copy(text = "go  囲碁"), button),
            screen(field.copy(text = "Go 囲碁"), button), screen(field.copy(text = "$query "), button),
            screen(field, field, button), screen(field), screen(field, button, button),
            screen(field, button.copy(description = "投稿")), screen(field, button.copy(clickable = false)),
            screen(field, button, Node(password = true)), screen(field, button, Node(text = "アクセス制限")),
            screen(field, button, Node(prefix + "search_results_header")))) {
            var reads = 0
            assertEquals(Outcome.STOPPED, XSearchConfirmation(query).submit(0, { true },
                { if (++reads == 1) valid else next }, { error("unexpected click") }))
            assertEquals(2, reads)
        }
    }

    @Test fun cancellationBeforeEitherReadOrDispatch() {
        for (stop in 0..2) {
            var reads = 0
            assertEquals(Outcome.STOPPED, XSearchConfirmation(query).submit(0, { reads < stop },
                { reads++; valid }, { error("cancelled") }))
            assertEquals(stop, reads)
        }
    }

    @Test fun dispatchOnceEvenOnUnknownAndNeverInferResults() = runBlocking {
        for (response in listOf(true, false, null)) {
            val gate = XSearchConfirmation(query)
            var clicks = 0
            val result = gate.submit(0, { true }, { valid }) {
                assertEquals(1, it)
                clicks++
                response ?: error("lost response")
            }
            assertEquals(if (response == true) Outcome.ACCEPTED else Outcome.UNKNOWN, result)
            if (result == Outcome.ACCEPTED) {
                var polls = 0
                assertEquals(XResultRecovery.Outcome.TIMED_OUT, XResultRecovery.observe({ true },
                    { assertEquals(750L, it) }, { polls++; XResultRecovery.Signal.PENDING }))
                assertEquals(8, polls)
            }
            assertEquals(Outcome.STOPPED, gate.submit(0, { true }, { valid }) { clicks++; true })
            assertEquals(1, clicks)
        }
    }
}
