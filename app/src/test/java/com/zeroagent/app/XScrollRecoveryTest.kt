package com.zeroagent.app

import com.zeroagent.app.XScrollRecovery.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class XScrollRecoveryTest {
    private val prefix = "com.twitter.android:id/"
    private fun card(id: String, likes: String = "2 likes") =
        XPostRecordEvidence.fromCard(prefix + "tweet", "架空", "https://twitter.com/demo/status/$id?s=1\n$likes")

    private fun frame(vararg cards: XPostRecordEvidence.Record?, query: String = "架空", window: Int = 7) =
        XScrollRecovery.Frame(window,
            listOf(XSearchEvidence.Node(prefix + "search_results_header", text = "検索結果: $query")),
            XPostRecordEvidence.deduplicate(cards.filterNotNull()).map { it.status.id }.toSet())

    private val first = frame(card("11111"))
    private val next = frame(card("11111"), card("22222"))
    private var active = true
    private var actions = 0
    private val waits = mutableListOf<Long>()

    private fun advance(vararg frames: XScrollRecovery.Frame?, success: Boolean = true, cancel: Boolean = false): Outcome =
        runBlocking {
            val stream = frames.iterator()
            XScrollRecovery.advance("架空", 7, { active }, { stream.next() }, { actions++; success },
                { waits += it; if (cancel) active = false })
        }

    @Test fun oldCardAndIncompleteEdgeDoNotConsumeTheNextPage() {
        val edge = frame(card("11111", "3 likes"), card("11111", "3 likes"), card("22222", ""))
        assertEquals(setOf("11111"), edge.ids)
        assertEquals(setOf("11111", "22222"), next.ids)
        assertEquals(Outcome.READY, advance(first, edge, next))
        assertEquals(listOf(1600L, 750L), waits)
        assertEquals(1, actions)
    }

    @Test fun normalOverlapNeedsNoExtraWait() {
        assertEquals(Outcome.READY, advance(first, next))
        assertEquals(listOf(1600L), waits)
    }

    @Test fun noVerifiedBaselineKeepsImagePath() {
        assertEquals(Outcome.UNCOMPARABLE, advance(frame(), frame()))
        assertEquals(listOf(1600L), waits)
    }

    @Test fun imageOnlyDestinationIsNotMistakenForAnUnchangedCard() {
        assertEquals(Outcome.UNCOMPARABLE, advance(first, frame(), frame(), frame()))
        assertEquals(3, waits.size)
        assertEquals(1, actions)
    }

    @Test fun noProgressIncludingConflictingCardsIsBounded() {
        val conflict = frame(card("22222"), card("22222", "4 likes"))
        assertEquals(Outcome.NO_PROGRESS, advance(first, first, conflict, first))
        assertEquals(3, waits.size)
        assertEquals(1, actions)
    }

    @Test fun foreignForegroundWindowOrQueryStops() {
        for (bad in listOf(null, frame(window = 8), frame(query = "別語"))) {
            assertEquals(Outcome.CHANGED_SURFACE, advance(bad))
            assertEquals(Outcome.CHANGED_SURFACE, advance(first, bad))
        }
        assertEquals(3, actions)
    }

    @Test fun failedActionNeverWaits() {
        assertEquals(Outcome.UNAVAILABLE, advance(first, success = false))
        assertEquals(0, waits.size)
        assertEquals(1, actions)
    }

    @Test fun cancelledDuringWaitNeverReadsAgain() {
        assertEquals(Outcome.CANCELLED, advance(first, cancel = true))
        assertEquals(1, actions)
    }
}
