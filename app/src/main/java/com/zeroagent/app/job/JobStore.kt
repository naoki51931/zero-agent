package com.zeroagent.app.job

/** One anonymous operation per generation. No dispatch capability, payload or clock. */
internal class JobStore(private val slot: Slot, private val verifier: Verifier) {
    enum class Route { DEDICATED, GENERIC }
    enum class Risk { LOCAL, PAID, GENERATION, EXTERNAL, UNKNOWN }
    enum class Phase { ACTIVE, PAUSED, STOPPED, CANCELLED }
    enum class Outcome { READY, UNCERTAIN, ACCEPTED, NOT_ACCEPTED, VERIFIED }

    // IDs are store-local counters. Operation and request are scoped by generation.
    data class State(
        val job: Long, val generation: Long, val version: Long,
        val operation: Long, val request: Long, val route: Route, val risk: Risk,
        val phase: Phase, val outcome: Outcome
    ) {
        val pending get() = outcome == Outcome.UNCERTAIN || outcome == Outcome.ACCEPTED
        val ended get() = phase == Phase.STOPPED || phase == Phase.CANCELLED

        fun valid(): Boolean =
            job > 0 && job == generation && generation < Long.MAX_VALUE && generation <= version &&
                operation == 1L && request > generation && request - generation == 1L &&
                version - generation >= (if (phase == Phase.ACTIVE) 0 else 1) + when (outcome) {
                    Outcome.READY -> 0
                    Outcome.UNCERTAIN -> 1
                    Outcome.ACCEPTED, Outcome.NOT_ACCEPTED -> 2
                    Outcome.VERIFIED -> 3
                }
    }

    // Logical v1 budget: schema (4), five Longs and four one-byte tags.
    // Only a provisioned virgin slot may contain a null state.
    data class Record(val schema: Int, val size: Int, val state: State?)
    enum class Write { COMMITTED, CONFLICT, FAILED, UNKNOWN }

    /**
     * Trusted boundary shared across all owners. Linearizable full-record CAS.
     * Reject missing, torn, untrusted/restored or noncanonical data before decoding.
     * Bound input before allocation. Never coerce numeric fields or default to virgin.
     * Fence ambiguous writes before allowing another transaction: expose the latest
     * committed record or stay unavailable. Failed pre-marker writes must quarantine
     * the slot for manual review. No late commits or backup import/export.
     */
    interface Slot {
        fun read(): Record?
        fun compareAndSet(expected: Record, replacement: Record): Write
    }

    sealed interface Read {
        data object Manual : Read
        data class Snapshot(val state: State?) : Read
    }

    // A fresh, process-local challenge per independent observation, never persisted.
    class Probe(val state: State)
    enum class Finding { UNKNOWN, NOT_ACCEPTED, ACCEPTED, VERIFIED }
    class Proof(val probe: Probe, val observed: State, val finding: Finding)
    fun interface Verifier {
        /** Trusted adapter must independently establish identity, freshness and finality. */
        fun observe(probe: Probe): Proof?
    }

    enum class Change { SAVED, REJECTED, MANUAL }

    fun read(): Read {
        val record = try { slot.read() } catch (_: Exception) { null } ?: return Read.Manual
        val state = record.state
        if (record.schema != 1 || record.size != (if (state == null) 4 else 48) ||
            state?.valid() == false
        ) return Read.Manual
        return Read.Snapshot(state)
    }

    private fun write(before: State?, after: State): Write {
        if (!after.valid()) return Write.FAILED
        return try {
            slot.compareAndSet(Record(1, if (before == null) 4 else 48, before), Record(1, 48, after))
        } catch (_: Exception) {
            Write.UNKNOWN
        }
    }

    private fun save(before: State?, after: State): Change {
        return when (write(before, after)) {
            Write.COMMITTED -> Change.SAVED
            Write.CONFLICT -> Change.REJECTED
            Write.UNKNOWN, Write.FAILED -> Change.MANUAL
        }
    }

    fun start(expected: State?, route: Route, risk: Risk): Change {
        val current = read() as? Read.Snapshot ?: return Change.MANUAL
        if (current.state != expected || expected != null && (!expected.ended || expected.pending))
            return Change.REJECTED
        val id = (expected?.version ?: 0L) + 1
        if (id <= 0 || id == Long.MAX_VALUE) return Change.MANUAL
        return save(expected, State(id, id, id, 1, id + 1, route, risk, Phase.ACTIVE, Outcome.READY))
    }

    private inline fun update(expected: State, next: (State) -> State?): Change {
        val current = read() as? Read.Snapshot ?: return Change.MANUAL
        if (current.state != expected) return Change.REJECTED
        if (expected.version == Long.MAX_VALUE) return Change.MANUAL
        val replacement = next(expected) ?: return Change.REJECTED
        return save(expected, replacement.copy(version = expected.version + 1))
    }

    fun mark(expected: State) = update(expected) {
        if (it.phase == Phase.ACTIVE && it.outcome == Outcome.READY)
            it.copy(outcome = Outcome.UNCERTAIN) else null
    }

    fun interrupt(expected: State, phase: Phase): Change {
        if (phase == Phase.STOPPED || phase == Phase.CANCELLED) return end(expected, phase)
        return update(expected) {
            when {
                it.ended || it.phase == phase -> null
                phase == Phase.ACTIVE && (it.phase != Phase.PAUSED || it.pending) -> null
                else -> it.copy(phase = phase)
            }
        }
    }

    // SAVED acknowledges only the terminal intent. Cancellation subsumes stop.
    private fun end(expected: State, phase: Phase): Change {
        if (!expected.valid()) return Change.REJECTED
        var previous = expected
        repeat(3) {
            val snapshot = read() as? Read.Snapshot ?: return Change.MANUAL
            val current = snapshot.state ?: return Change.REJECTED
            if (current.job != expected.job || current.generation != expected.generation ||
                current.operation != expected.operation || current.request != expected.request ||
                current.route != expected.route || current.risk != expected.risk ||
                current.version < previous.version ||
                (current.version == previous.version && current != previous)
            ) return Change.REJECTED
            if (current.phase == phase || current.phase == Phase.CANCELLED) return Change.SAVED
            if (current.version == Long.MAX_VALUE) return Change.MANUAL
            val next = current.copy(phase = phase, version = current.version + 1)
            when (write(current, next)) {
                Write.COMMITTED -> return Change.SAVED
                Write.CONFLICT -> previous = current
                Write.FAILED, Write.UNKNOWN -> return Change.MANUAL
            }
        }
        return Change.MANUAL
    }

    fun reconcile(expected: State) = update(expected) { state ->
        if (!state.pending) return@update null
        val probe = Probe(state)
        val proof = try { verifier.observe(probe) } catch (_: Exception) { null }
            ?: return Change.MANUAL
        if (proof.probe !== probe || proof.observed != state) return@update null
        val outcome = when (proof.finding) {
            Finding.UNKNOWN -> return Change.MANUAL
            Finding.NOT_ACCEPTED -> if (state.outcome == Outcome.UNCERTAIN)
                Outcome.NOT_ACCEPTED else return@update null
            Finding.ACCEPTED -> if (state.outcome == Outcome.UNCERTAIN)
                Outcome.ACCEPTED else return@update null
            Finding.VERIFIED -> if (state.outcome == Outcome.ACCEPTED)
                Outcome.VERIFIED else return@update null
        }
        state.copy(outcome = outcome)
    }
}
