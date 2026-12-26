package com.zeroagent.app

/** Detached protocol. Keep Issuer at the trusted ledger boundary. */
internal class ReadSession<V : Any, D : Any> private constructor(
    private val source: Source<V>,
    private val compare: (V, V) -> D?
) {
    data class Scope(
        val job: Long, val generation: Long, val operation: Long, val request: Long,
        val window: Long, val version: Long, val epoch: Long, val field: Any,
        val start: Long, val expires: Long
    ) {
        fun valid() = job > 0 && generation > 0 && operation > 0 && request > 0 &&
            window > 0 && version > 0 && epoch > 0 && start >= 0 && expires > start
    }

    interface Ticket
    class Capture
    sealed class Pairing(val scope: Scope) : Ticket {
        val first = Capture()
        val second = Capture()
    }

    private class Issued(scope: Scope) : Pairing(scope)

    interface Source<V> {
        fun current(): Scope?
        fun clock(): Long
        // No expected capture argument. Supply independently bound acquisition metadata.
        fun acquire(): Root<V>?
    }

    interface Root<V> {
        fun scan(): Proof<V>?
        fun release(): Boolean
    }

    // origin identifies the underlying acquisition, never a recycled platform handle.
    // value must be a detached immutable snapshot.
    class Proof<V>(
        val capture: Capture, val scope: Scope, val field: Any, val origin: Any,
        val complete: Boolean, val value: V
    )

    class Issuer<V : Any, D : Any>(source: Source<V>, compare: (V, V) -> D?) {
        val reader = ReadSession(source, compare)

        // Only a fresh ledger event may replace the slot. Invalid events also fence it.
        fun replace(scope: Scope?): Pairing? {
            val next = scope?.takeIf { it.valid() }?.let { Issued(it) }
            synchronized(reader.lock) {
                reader.live = next
                reader.phase = Phase.READY
            }
            return next
        }

        fun stop() { replace(null) }
    }

    class Record<D>(val ticket: Ticket, val decision: D, val tick: Long)
    private enum class Phase { READY, FIRST, SECOND, JUDGING }
    private val lock = Any()
    private var live: Pairing? = null
    private var phase = Phase.READY
    private var record: Record<D>? = null

    fun lastCommit() = synchronized(lock) { record }

    fun run(ticket: Ticket?, enabled: Boolean = false): Record<D>? {
        if (!enabled || Thread.currentThread().isInterrupted) return null
        val pair = synchronized(lock) {
            val p = live ?: return null
            if (p !== ticket || phase != Phase.READY) return null
            phase = Phase.FIRST
            p
        }
        val scope = pair.scope
        var time = scope.start

        fun guard(expected: Phase, next: Phase = expected) {
            check(!Thread.currentThread().isInterrupted)
            synchronized(lock) {
                check(live === pair && phase == expected)
                phase = next
            }
        }

        fun sample(stage: Phase) {
            guard(stage)
            check(source.current() === scope)
            guard(stage)
            val now = source.clock()
            guard(stage)
            check(now >= time && now < scope.expires)
            time = now
        }

        fun read(stage: Phase, capture: Capture): Proof<V> {
            sample(stage)
            guard(stage)
            val root = checkNotNull(source.acquire())
            val proof = try {
                guard(stage)
                checkNotNull(root.scan())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } finally {
                // Mandatory cleanup even when acquire or scan returned after revocation.
                check(root.release())
            }
            guard(stage)
            check(proof.complete && proof.capture === capture &&
                proof.scope === scope && proof.field === scope.field)
            sample(stage)
            return proof
        }

        try {
            val first = read(Phase.FIRST, pair.first)
            val firstTick = time
            guard(Phase.FIRST, Phase.SECOND)
            val second = read(Phase.SECOND, pair.second)
            check(first.origin !== second.origin && time > firstTick)
            guard(Phase.SECOND, Phase.JUDGING)
            val decision = compare(first.value, second.value) ?: return null
            sample(Phase.JUDGING)
            val accepted = Record(pair, decision, time)
            if (Thread.currentThread().isInterrupted) return null
            return synchronized(lock) {
                if (live !== pair || phase != Phase.JUDGING) return null
                record = accepted
                live = null
                accepted
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } catch (_: Exception) {
            return null
        } finally {
            synchronized(lock) { if (live === pair) live = null }
        }
    }
}
