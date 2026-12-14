package com.zeroagent.app

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class CandidateIntegrationTest {
    private val screen = CandidateWindow("app", 4, "visible")
    private val effects = mutableListOf<String>()
    private val ok = OpenRouterActionGateway.Reply(200,
        """{"choices":[{"message":{"content":"candidate"}}]}""")

    private fun dispatch(p: CandidateProposal<String>, current: CandidateTicket?,
                         automatic: Boolean, front: CandidateWindow? = screen, now: Long = 5) {
        if (current != null && p.matches(current, automatic)) {
            current.execute("app", 4, { front }, { now }) {
                effects.add("${p.index}:${p.action}")
            }
        }
    }

    @Test fun onlyOriginalApprovalModeAndCurrentObservationCanDispatchOnce() {
        for (auto in listOf(false, true)) {
            val ticket = CandidateTicket(screen, 0)
            val p = CandidateProposal(ticket, 7, auto, "current")
            dispatch(p, null, auto)
            dispatch(p, CandidateTicket(screen, 0), auto)
            dispatch(p, ticket, !auto)
            assertTrue(effects.isEmpty())
            ticket.onEvent(false)
            dispatch(p, ticket, auto)
            dispatch(p, ticket, auto)
            assertEquals(listOf("7:current"), effects)
            effects.clear()
        }
    }

    @Test fun windowChangeAndSlowReplyNeverDispatchEvenOnReturn() {
        for (auto in listOf(false, true)) for (reason in listOf("switch", "expired", "return")) {
            val ticket = CandidateTicket(screen, 0)
            val p = CandidateProposal(ticket, 2, auto, "old")
            val now = if (reason == "expired") 30001L else 10L
            ticket.onEvent(reason == "return")
            assertEquals(reason == "switch", ticket.isFresh(now))
            dispatch(p, ticket, auto, if (reason == "switch") screen.copy(id = 5) else screen, now)
            dispatch(p, ticket, auto)
        }
        assertTrue(effects.isEmpty())
    }

    @Test fun stoppedReplyCannotOverwriteNextApprovalAtSameIndex() = runBlocking {
        for (auto in listOf(false, true)) {
            val owner = BrowserRequest()
            val old = CandidateTicket(screen, 0)
            val next = CandidateTicket(screen, 1)
            var pending: CandidateProposal<String>? = null
            lateinit var late: Continuation<OpenRouterActionGateway.Reply>
            var sends = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                if (++sends == 1) suspendCoroutine { late = it } else ok
            }
            fun request(ticket: CandidateTicket, label: String) = owner.launch(this) {
                val reply = gateway.complete("fake", "fake/model", JSONArray().put("page"))
                if (reply is OpenRouterActionGateway.Outcome.Content && ticket.isFresh(5)) {
                    pending = CandidateProposal(ticket, 3, auto, label)
                    if (auto) dispatch(pending!!, ticket, true)
                }
            }
            request(old, "old")
            yield()
            owner.stop()
            request(next, "new")
            yield()
            late.resume(ok)
            yield()
            assertEquals("new", pending?.action)
            assertEquals(2, sends)
            if (!auto) {
                assertTrue(effects.isEmpty())
                dispatch(pending!!, next, false)
            }
            assertEquals(listOf("3:new"), effects)
            effects.clear()
        }
    }

    @Test fun paymentAndRateLimitStopBeforeAnyAdditionalSendOrAction() = runBlocking {
        for (code in listOf(402, 429)) for (goal in listOf(false, true)) {
            var sends = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                sends++
                OpenRouterActionGateway.Reply(code)
            }
            val failure = runCatching {
                if (goal && OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page"))
                    return@runCatching
                val reply = gateway.complete("fake", "fake/model", JSONArray().put("page"))
                if (reply is OpenRouterActionGateway.Outcome.Failed) reply.stop()
                effects.add("unexpected")
            }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("HTTP $code"))
            assertEquals(1, sends)
            assertTrue(effects.isEmpty())
        }
    }
}
