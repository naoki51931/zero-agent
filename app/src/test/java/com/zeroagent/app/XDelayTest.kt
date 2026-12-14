package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Outcome
import com.zeroagent.app.XResultRecovery.Signal
import com.zeroagent.app.XSearchConfirmation.Window
import com.zeroagent.app.XSearchEvidence.Node
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class XDelayTest {
    private val window = Window("com.twitter.android", 7)
    private val spinner = Node(progressBar = true)
    private val header = Node("com.twitter.android:id/search_results_header", text = "Search results for abc")
    private val empty = Node("com.twitter.android:id/search_results_empty", text = "No results for abc")
    private var now = 0L
    private var active = true
    private val session = XResultSession("abc", window) { active }.also { it.event(window) }
    private val reads = mutableListOf<Long>()

    private fun waitForUi(pause: (Long) -> Unit = { now += it }, ui: () -> List<Node>): Outcome =
        runBlocking {
            XResultRecovery.observe({ active }, { pause(it) }, {
                reads.add(now)
                session.observe("abc", ui())
            }, { now })
        }

    @Test fun delayedResultNeedsTwoMatchingReads() {
        assertEquals(Outcome.RESULTS, waitForUi { listOf(if (now < 6100) spinner else header) })
        assertEquals(listOf(750L, 2250L, 3750L, 5250L, 6750L, 7500L), reads)
    }

    @Test fun delayedEmptyIsDistinct() {
        assertEquals(Outcome.EMPTY, waitForUi { listOf(if (reads.size == 1) spinner else empty) })
        assertEquals(3, reads.size)
    }

    @Test fun unknownNeverProvesResults() {
        assertEquals(Outcome.TIMED_OUT, waitForUi { listOf(Node(text = "Loading")) })
        assertEquals(8, reads.size)
        assertEquals(6000L, now)
    }

    @Test fun spinnerClampsLastDelayAndSkipsExpiredRead() {
        assertEquals(Outcome.TIMED_OUT, waitForUi { listOf(spinner) })
        assertEquals(10000L, now)
        assertEquals(7, reads.size)
    }

    @Test fun lateReadCannotAuthorizeResults() {
        assertEquals(Outcome.TIMED_OUT, waitForUi {
            if (reads.size == 2) now += 10000
            listOf(header)
        })
    }

    @Test fun slowFirstObservation() {
        assertEquals(Outcome.TIMED_OUT, runBlocking {
            XResultRecovery.observe({ true }, { now += it }, { now += 10000; Signal.RESULTS }, { now })
        })
    }

    @Test fun stopDuringDelayWins() {
        assertEquals(Outcome.CANCELLED, waitForUi({ now += it; active = false }) { error("read") })
    }

    @Test fun ambiguousOrRestrictedUiStops() {
        for (other in listOf(header, empty, Node(text = "ログイン"), Node(text = "アクセス制限"))) {
            val attempt = XResultSession("abc", window) { true }.also { it.event(window) }
            assertEquals(Signal.BLOCKED, runBlocking {
                var signal = Signal.PENDING
                val result = XResultRecovery.observe({ true }, { now += it }, {
                    attempt.observe("abc", listOf(spinner, other)).also { signal = it }
                }, { now })
                assertEquals(Outcome.BLOCKED, result)
                signal
            })
        }
    }

    @Test fun anotherWindowStops() {
        session.event(window.copy(id = 8))
        assertEquals(Outcome.WRONG_WINDOW, waitForUi { listOf(header) })
    }

    @Test fun differentQueryStops() {
        assertEquals(Outcome.BLOCKED, waitForUi { listOf(header.copy(text = "Search results for abcdef")) })
    }
}
