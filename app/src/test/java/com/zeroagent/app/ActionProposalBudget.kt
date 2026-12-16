package com.zeroagent.app

import java.math.BigInteger

// Synthetic units only. Both rates are in micro-units per million tokens.
internal data class ProposalBounds(
    val inputTokens: Long?,
    val outputTokens: Long?,
    val inputRate: Long?,
    val outputRate: Long?
) {
    fun estimate(): Estimate? {
        fun positive(value: Long?) = value?.takeIf { it > 0 }?.toBigInteger()
        val input = (positive(inputTokens) ?: return null) * (positive(inputRate) ?: return null)
        val output = (positive(outputTokens) ?: return null) * (positive(outputRate) ?: return null)
        val million = 1_000_000.toBigInteger()
        // Round the combined amount up once, without overflowing intermediate products.
        return Estimate((input + output + million - BigInteger.ONE) / million)
    }
}

internal data class Estimate(val micros: BigInteger)
internal data class ConfirmedCharge(val micros: Long)

// One fake ledger per task. Keep terminal IDs to prevent replay.
internal class FakeProposalLedger(private val limitMicros: Long) {
    private enum class State { RESERVED, SENT, UNKNOWN, CANCELLED, SETTLED }
    private data class Entry(val estimate: Estimate, var state: State = State.RESERVED)

    private val entries = mutableMapOf<String, Entry>()
    var confirmedMicros: BigInteger = BigInteger.ZERO
        private set

    val heldMicros: BigInteger
        @Synchronized get() = entries.values.filter {
            it.state in setOf(State.RESERVED, State.SENT, State.UNKNOWN)
        }.sumOf { it.estimate.micros }

    @Synchronized
    fun reserve(id: String, bounds: ProposalBounds): Boolean {
        val estimate = bounds.estimate() ?: return false
        if (id.isBlank() || id in entries || entries.values.any { it.state == State.UNKNOWN }) return false
        if (confirmedMicros + heldMicros + estimate.micros > limitMicros.toBigInteger()) return false
        entries[id] = Entry(estimate)
        return true
    }

    @Synchronized
    fun cancelBeforeSend(id: String) = transition(id, State.CANCELLED)

    @Synchronized
    fun markSent(id: String) = transition(id, State.SENT)

    private fun transition(id: String, next: State): Boolean {
        val entry = entries[id] ?: return false
        if (entry.state != State.RESERVED) return false
        if (next == State.SENT && (entries.values.any { it.state == State.UNKNOWN } ||
                confirmedMicros + heldMicros > limitMicros.toBigInteger())) return false
        entry.state = next
        return true
    }

    // A missing response or missing charge leaves the reservation outstanding.
    @Synchronized
    fun settle(id: String, charge: ConfirmedCharge?): Boolean {
        val entry = entries[id] ?: return false
        if (entry.state != State.SENT && entry.state != State.UNKNOWN) return false
        if (charge == null || charge.micros < 0) {
            entry.state = State.UNKNOWN
            return false
        }
        confirmedMicros += charge.micros.toBigInteger()
        entry.state = State.SETTLED
        return true
    }
}
