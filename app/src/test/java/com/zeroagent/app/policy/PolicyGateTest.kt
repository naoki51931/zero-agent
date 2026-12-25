package com.zeroagent.app.policy

import com.zeroagent.app.policy.Decision.ALLOW_ONCE
import com.zeroagent.app.policy.Decision.DENY
import com.zeroagent.app.policy.PolicyGate.Approval
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PolicyGateTest {
    private val scope = Scope("job", 1, "screen", "op", "query", "猫", Purpose.SEARCH, Risk.LOCAL_FILL, 100)
    private val field = FieldBinding("screen", "query", Risk.LOCAL_FILL)
    private val screen = Observation("screen", listOf("query", "memo"))
    private var time = 99L
    private val gate = PolicyGate(ConfirmedIntent(scope, field)) { time }
    private val token = Approval.confirmed(scope, field)

    private fun decide(
        proposed: Scope = scope,
        observed: Observation = screen,
        current: FieldBinding? = field,
        approval: Approval? = token
    ) = gate.decide(FillProposal(proposed), observed, current, approval)

    @Test fun explicitSearchOnlyOnce() {
        gate.replaceApproval(token)
        assertEquals(ALLOW_ONCE, decide())
        assertEquals(DENY, decide())
        val fresh = Approval.confirmed(scope, field)
        gate.replaceApproval(fresh)
        assertEquals(DENY, decide(approval = fresh))
    }

    @Test fun noExplicitApproval() {
        assertEquals(DENY, decide(approval = null))
        assertEquals(DENY, decide())
    }

    @Test fun negativeInstructionDoesNotAuthorizeMentionedValue() {
        // Fake UI declines to issue an intent for "猫は入力しない".
        val denied = PolicyGate(intent = null) { time }
        denied.replaceApproval(token)
        assertEquals(DENY, denied.decide(FillProposal(scope), screen, field, token))
    }

    @Test fun screenOnlyValueCannotReplaceUserValue() {
        gate.replaceApproval(token)
        val page = screen.copy(candidates = listOf("query", "犬"))
        assertEquals(DENY, decide(scope.copy(value = "犬"), page))
    }

    @Test fun historyOrModelValueAloneIsNotConsent() {
        val unconfirmed = PolicyGate(intent = null) { time }
        assertEquals(DENY, unconfirmed.decide(FillProposal(scope), screen, field, null))
    }

    @Test fun unknownPaidOutcomeBlocksEvenRelabelledRetry() {
        // Fake owner invalidates on an indeterminate prior result, before any retry.
        gate.replaceApproval(token)
        gate.invalidate()
        var sends = 0
        for (risk in listOf(Risk.PAYMENT, Risk.LOCAL_FILL)) {
            if (decide(scope.copy(risk = risk)) == ALLOW_ONCE) sends++
        }
        assertEquals(0, sends)
    }

    @Test fun everyScopeDifferenceDeniedOnProposalAndApproval() {
        for (other in listOf(
            scope.copy(job = "old"), scope.copy(generation = 2), scope.copy(observation = "old"),
            scope.copy(operation = "other"), scope.copy(target = "memo"), scope.copy(value = "猫 "),
            scope.copy(purpose = Purpose.OTHER), scope.copy(risk = Risk.AUTH), scope.copy(expiresAt = 101)
        )) {
            val valid = Approval.confirmed(scope, field)
            gate.replaceApproval(valid)
            assertEquals(DENY, decide(other, approval = valid))
            val wrong = Approval.confirmed(other, field)
            gate.replaceApproval(wrong)
            assertEquals(DENY, decide(approval = wrong))
        }
    }

    @Test fun sameStringsCannotProveSameField() {
        gate.replaceApproval(token)
        assertEquals(DENY, decide(current = FieldBinding("screen", "query", Risk.LOCAL_FILL)))
        assertEquals(DENY, decide())
    }

    @Test fun missingProofDenied() {
        gate.replaceApproval(token)
        assertEquals(DENY, decide(current = null))
    }

    @Test fun ambiguousFieldDenied() {
        gate.replaceApproval(token)
        assertEquals(DENY, decide(observed = Observation("screen", listOf("query", "query"))))
    }

    @Test fun changedObservationCannotBeRestored() {
        gate.replaceApproval(token)
        assertEquals(DENY, decide(observed = screen.copy(id = "new")))
        assertEquals(DENY, decide())
    }

    @Test fun stopBlocksLateApproval() {
        gate.invalidate()
        gate.replaceApproval(token)
        assertEquals(DENY, decide())
    }

    @Test fun withdrawnApprovalCannotBeReinstalled() {
        gate.replaceApproval(token)
        gate.replaceApproval(null)
        gate.replaceApproval(token)
        assertEquals(DENY, decide())
    }

    @Test fun supersededApprovalDeniedEvenWithSameScope() {
        gate.replaceApproval(token)
        val next = Approval.confirmed(scope, field)
        gate.replaceApproval(next)
        assertEquals(DENY, decide())
        assertEquals(ALLOW_ONCE, decide(approval = next))
    }

    @Test fun deadlineExclusive() {
        gate.replaceApproval(token)
        time = 100
        assertEquals(DENY, decide())
        time = 101
        assertEquals(DENY, decide())
    }

    @Test fun protectedAndUnknownRisksNeverAllowedEvenWithMatchingApproval() {
        for (risk in listOf(Risk.PAYMENT, Risk.AUTH, Risk.EXTERNAL, Risk.UNKNOWN)) {
            val s = scope.copy(risk = risk)
            val binding = FieldBinding("screen", "query", risk)
            val owner = PolicyGate(ConfirmedIntent(s, binding)) { time }
            repeat(2) {
                val explicit = Approval.confirmed(s, binding)
                owner.replaceApproval(explicit)
                assertEquals(DENY, owner.decide(FillProposal(s), screen, binding, explicit))
            }
        }
    }

    @Test fun concurrentConsumersGetExactlyOnePermission() {
        gate.replaceApproval(token)
        val pool = Executors.newFixedThreadPool(2)
        val barrier = CyclicBarrier(2)
        try {
            val results = List(2) {
                pool.submit<Decision> {
                    barrier.await(5, TimeUnit.SECONDS)
                    decide()
                }
            }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(mapOf(ALLOW_ONCE to 1, DENY to 1), results.groupingBy { it }.eachCount())
        } finally {
            pool.shutdownNow()
        }
    }
}
