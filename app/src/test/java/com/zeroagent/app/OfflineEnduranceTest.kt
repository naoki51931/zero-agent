package com.zeroagent.app

import android.content.Context
import com.zeroagent.app.XResultRecovery.Outcome
import com.zeroagent.app.XResultRecovery.Signal
import com.zeroagent.app.XSearchEvidence.Node
import java.net.SocketTimeoutException
import java.util.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.MockMakers
import org.mockito.Mockito

class OfflineEnduranceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test(timeout = 60_000)
    fun repeatedObservationsAndIndependentGoalChecks() = runBlocking {
        val context = Mockito.mock(Context::class.java, Mockito.withSettings().mockMaker(MockMakers.SUBCLASS))
        Mockito.`when`(context.filesDir).thenReturn(temp.root)
        val memory = EpisodeMemory(context)
        val file = temp.root.resolve("agent_episodes.json")
        val random = Random(6006)
        var simulatedMs = 0L
        var peakBytes = 0L
        var sends = 0
        var cycle = 0
        val verifier = OpenRouterGoalVerifier(OpenRouterActionGateway { _, payload ->
            check(++sends == cycle + 1) { "duplicate request at $cycle" }
            check(payload.contains("goal-$cycle!")) { "stale goal at $cycle" }
            when (cycle % 4) {
                0 -> OpenRouterActionGateway.Reply(200,
                    """{"choices":[{"message":{"content":"{\"completed\":true}"}}]}""")
                1 -> OpenRouterActionGateway.Reply(429)
                2 -> throw SocketTimeoutException()
                else -> OpenRouterActionGateway.Reply(200, "{}")
            }
        })
        val expected = listOf(Outcome.TIMED_OUT, Outcome.RESULTS, Outcome.BLOCKED,
            Outcome.CANCELLED, Outcome.EMPTY)
        repeat(600) { index ->
            cycle = index
            val query = "fixture-$index"
            val target = expected[index % expected.size]
            val waits = if (target == Outcome.TIMED_OUT) 8 else random.nextInt(8) + 1
            var pauses = 0
            var reads = 0
            var active = true
            val observed = XResultRecovery.observe({ active }, { ms ->
                check(++pauses <= waits && ms == 750L) { "$query excess or invalid wait" }
                simulatedMs += ms
                if (target == Outcome.CANCELLED && pauses == waits) active = false
            }, {
                check(++reads == pauses && active) { "$query duplicate or late read" }
                val label = when {
                    reads < waits || target == Outcome.TIMED_OUT -> "Search results for fixture-${index - 1}"
                    target == Outcome.EMPTY -> "No results for $query"
                    else -> "Search results for $query"
                }
                val nodes = listOf(Node("com.twitter.android:id/search_results_header", text = label),
                    Node(password = target == Outcome.BLOCKED && reads == waits))
                if (XSearchEvidence.isBlocked(nodes)) Signal.BLOCKED
                else when (XSearchEvidence.destination(nodes, query)) {
                    XSearchEvidence.Destination.RESULTS -> Signal.RESULTS
                    XSearchEvidence.Destination.EMPTY -> Signal.EMPTY
                    XSearchEvidence.Destination.UNCONFIRMED -> Signal.PENDING
                }
            })
            assertEquals(query, target, observed)
            assertEquals(query, waits, pauses)
            assertEquals(query, if (active) waits else waits - 1, reads)

            // Separate, freshly requested generic task, never a retry of the search.
            val goal = "goal-$index!"
            val screen = "page-$index"
            val confirmed = verifier.verify("fixture", "fake/model", goal, screen)
            assertEquals(goal, index + 1, sends)
            assertEquals(goal, index % 4 == 0, confirmed)
            val host = "fixture.invalid"
            val result = EpisodeOutcomeVerifier.classify(EpisodeOutcomeVerifier.Evidence(
                host, host, "/before", "/after", "before", screen, screen, confirmed))
            assertEquals(goal, if (confirmed) "success" else "unknown", result.outcome)
            memory.record(host, goal, "navigate", "before", screen, result.outcome, result.reason)
            peakBytes = maxOf(peakBytes, file.length())
            check(file.length() in 1L..100_000L) { "$goal unexpected history size ${file.length()}" }
            val rows = memory.list()
            val range = maxOf(0, index - 199)..index
            assertEquals(goal, range.count(), rows.size)
            assertEquals(goal, range.map { "goal-$it!" }.toSet(), rows.map { it.goal }.toSet())
            val saved = rows.single { it.goal == goal }
            assertEquals(goal, result.outcome, saved.outcome)
            assertEquals(goal, result.reason, saved.reason)
        }
        assertEquals(5, memory.recall("fixture.invalid", "").size)
        assertEquals(listOf(file), temp.root.listFiles()!!.toList())
        println("T06 simulatedMs=$simulatedMs sends=$sends peakBytes=$peakBytes")
    }
}
