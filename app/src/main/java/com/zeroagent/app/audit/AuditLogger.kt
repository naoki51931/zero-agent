package com.zeroagent.app.audit

/** One trusted owner and one initially empty journal per instance. No execution hooks. */
internal class AuditLogger(private val journal: Journal, private val clock: () -> Long) {
    companion object { const val LIMIT = 256 }

    enum class Scope { JOB, GENERATION, OPERATION }
    enum class Action { CLICK, FILL, SUBMIT, SAVE }
    enum class Stage { OBSERVE, POLICY, DISPATCH, RECEIPT, RESULT, STOP }
    enum class Evidence { NONE, OBSERVATION, POLICY, ACK, INDEPENDENT }
    enum class Event(val stage: Stage, val evidence: Evidence) {
        OBSERVED(Stage.OBSERVE, Evidence.OBSERVATION),
        ALLOWED(Stage.POLICY, Evidence.POLICY),
        DENIED(Stage.POLICY, Evidence.POLICY),
        SENT(Stage.DISPATCH, Evidence.NONE),
        ACCEPTED(Stage.RECEIPT, Evidence.ACK),
        REJECTED(Stage.RECEIPT, Evidence.ACK),
        VERIFIED(Stage.RESULT, Evidence.INDEPENDENT),
        FAILED(Stage.RESULT, Evidence.INDEPENDENT),
        UNKNOWN(Stage.RESULT, Evidence.NONE),
        CANCELLED(Stage.STOP, Evidence.NONE),
        INTERRUPTED(Stage.STOP, Evidence.NONE)
    }

    // Identity is checked by reference. Numeric values never come from the producer.
    class Ticket internal constructor()
    class Row(
        val sequence: Int, val tick: Long, val job: Int, val generation: Int,
        val operation: Int, val observation: Int, val action: Action, val event: Event
    )
    enum class Write { APPENDED, FAILED, UNKNOWN, CORRUPT }
    interface Journal {
        /** Atomic append at expected sequence. Report inconsistent prefix as CORRUPT. */
        fun append(row: Row): Write
        fun quarantine(): Boolean
    }
    enum class Status {
        RECORDED, DUPLICATE, CONFLICT, STALE, ORDER, STOPPED, BUSY,
        FULL, CLOCK, FAILED, UNKNOWN, CORRUPT, EXCEPTION
    }
    enum class Isolation { NONE, CONFIRMED, UNCONFIRMED }
    class Gap(val status: Status, val missing: Event, val isolation: Isolation)

    private var job = 0
    private var generation = 0
    private var operation = 0
    private var sequence = 0
    private var tick = -1L
    private var observation = 0
    private var current: Ticket? = null
    private var action = Action.CLICK
    private val stages = mutableMapOf<Stage, Event>()
    private var writing = false
    private var gap: Gap? = null

    @Synchronized fun gap(): Gap? = gap

    // A stopped generation cannot continue. An unresolved dispatch cannot be rotated away.
    @Synchronized fun begin(scope: Scope, kind: Action): Ticket? {
        if (writing || gap != null) return null
        if (current == null) {
            if (scope != Scope.JOB) return null
        } else if (Stage.STOP in stages) {
            if (scope == Scope.OPERATION) return null
        } else if (Stage.RESULT !in stages && Event.DENIED !in stages.values &&
            Event.REJECTED !in stages.values) return null
        if (scope == Scope.JOB) job++
        if (scope != Scope.OPERATION) generation++
        operation++
        stages.clear()
        action = kind
        return Ticket().also { current = it }
    }

    // Event identity = current ticket + stage. Duplicate never calls clock or storage.
    @Synchronized fun record(ticket: Ticket, event: Event): Status {
        if (writing) return Status.BUSY
        if (ticket !== current) return Status.STALE
        gap?.let { return it.status }
        stages[event.stage]?.let { return if (it == event) Status.DUPLICATE else Status.CONFLICT }
        if (Stage.STOP in stages) return Status.STOPPED
        if (!ordered(event)) return Status.ORDER
        writing = true
        try {
            if (sequence >= LIMIT) return block(Status.FULL, event)
            val now = try { clock() } catch (_: Exception) { return block(Status.CLOCK, event) }
            if (now < 0 || now < tick) return block(Status.CLOCK, event)
            val observed = event.evidence == Evidence.OBSERVATION || event.evidence == Evidence.INDEPENDENT
            val id = if (observed) observation + 1 else if (stages.isEmpty()) 0 else observation
            val row = Row(sequence + 1, now, job, generation, operation, id, action, event)
            val write = try { journal.append(row) } catch (_: Exception) {
                return block(Status.EXCEPTION, event, true)
            }
            when (write) {
                Write.FAILED -> return block(Status.FAILED, event)
                Write.UNKNOWN -> return block(Status.UNKNOWN, event, true)
                Write.CORRUPT -> return block(Status.CORRUPT, event, true)
                Write.APPENDED -> {
                    sequence++
                    tick = now
                    if (observed) observation = id
                    stages[event.stage] = event
                    return Status.RECORDED
                }
            }
        } finally {
            writing = false
        }
    }

    private fun ordered(event: Event): Boolean = when (event) {
        Event.OBSERVED -> stages.isEmpty()
        Event.ALLOWED, Event.DENIED -> Stage.OBSERVE in stages
        Event.SENT -> stages[Stage.POLICY] == Event.ALLOWED
        Event.ACCEPTED, Event.REJECTED -> Stage.DISPATCH in stages && Stage.RESULT !in stages
        Event.VERIFIED, Event.FAILED -> stages[Stage.RECEIPT] == Event.ACCEPTED
        Event.UNKNOWN -> Stage.DISPATCH in stages && stages[Stage.RECEIPT] != Event.REJECTED
        Event.CANCELLED, Event.INTERRUPTED -> true
    }

    private fun block(status: Status, event: Event, isolate: Boolean = false): Status {
        val isolation = if (!isolate) Isolation.NONE else {
            val ok = try { journal.quarantine() } catch (_: Exception) { false }
            if (ok) Isolation.CONFIRMED else Isolation.UNCONFIRMED
        }
        gap = Gap(status, event, isolation)
        return status
    }
}
