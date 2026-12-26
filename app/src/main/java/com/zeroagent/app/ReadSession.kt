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
    sealed class Pairing(val scope: Scope, val revision: Long) : Ticket {
        val first = Capture()
        val second = Capture()
    }

    private class Issued(scope: Scope, revision: Long) : Pairing(scope, revision)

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

        // Ledger revisions order all events, including stop and consent restoration.
        fun replace(revision: Long, scope: Scope): Pairing? = reader.transition(revision, scope)
        fun stop(revision: Long) { reader.transition(revision, null) }
    }

    // Preserve only the most recently issued request key across stop/completion.
    // Uniqueness beyond this slot belongs to the trusted ledger.
    private class Key(scope: Scope) {
        val job = scope.job
        val generation = scope.generation
        val operation = scope.operation
        val request = scope.request

        fun matches(s: Scope) = job == s.job && generation == s.generation &&
            operation == s.operation && request == s.request
    }

    private var latest = 0L
    private var lastKey: Key? = null

    private fun transition(revision: Long, scope: Scope?): Pairing? = synchronized(lock) {
        if (revision <= latest) return null
        latest = revision
        live = null
        phase = Phase.READY
        // Exhaustion is terminal. Never increment or wrap the external counter.
        if (revision == Long.MAX_VALUE || scope == null || !scope.valid() ||
            lastKey?.matches(scope) == true) return null
        lastKey = Key(scope)
        Issued(scope, revision).also { live = it }
    }

    sealed interface Record<D> {
        val ticket: Ticket
        val decision: D
        val tick: Long
    }

    private class Accepted<D>(
        override val ticket: Ticket, override val decision: D, override val tick: Long
    ) : Record<D>

    // Last successful commit only. No decision or snapshot is retained for reuse.
    sealed interface Audit {
        val revision: Long
        val tick: Long
    }

    private class Entry(val pair: Pairing, override val tick: Long) : Audit {
        override val revision = pair.revision
    }

    private enum class Phase { READY, FIRST, SECOND, JUDGING }
    private val lock = Any()
    private var live: Pairing? = null
    private var phase = Phase.READY
    private var history: Entry? = null

    fun audit(ticket: Ticket): Audit? = synchronized(lock) { history?.takeIf { it.pair === ticket } }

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
            var interrupted = false
            val proof = try {
                guard(stage)
                checkNotNull(root.scan())
            } catch (e: InterruptedException) {
                interrupted = true
                throw e
            } finally {
                // Mandatory cleanup even when acquire or scan returned after revocation.
                val worker = Thread.currentThread()
                val restore = interrupted || worker.isInterrupted
                try {
                    check(root.release())
                } finally {
                    if (restore) worker.interrupt()
                }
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
            val accepted = Accepted(pair, decision, time)
            val entry = Entry(pair, time)
            if (Thread.currentThread().isInterrupted) return null
            return synchronized(lock) {
                if (live !== pair || phase != Phase.JUDGING) return null
                history = entry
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
