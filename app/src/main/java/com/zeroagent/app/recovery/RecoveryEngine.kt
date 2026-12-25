package com.zeroagent.app.recovery

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class Failure {
    LOCAL, RULE_FAILED, AUTH, RATE, BALANCE, MALFORMED, TRANSPORT, UNKNOWN
}

internal enum class Effect { LOCAL, SEARCH_SUBMITTED, PAID, EXTERNAL, GENERATION, UNKNOWN }
internal enum class RunState { ACTIVE, STOPPED, CANCELLED, UNKNOWN }
internal enum class Evidence { CONFIRMED_FAILURE, AUTHENTICATED, AUTH_REQUIRED, UNKNOWN }

internal enum class Halt {
    STOPPED, CANCELLED, UNKNOWN, STALE_ACTION, STALE_READ, EXPIRED, UNAVAILABLE,
    ACTION_LIMIT, RECOVERY_LIMIT, CALL_LIMIT, COST, REPEAT, CYCLE, DUPLICATE,
    RATE, BALANCE, MALFORMED, TRANSPORT, OBSERVE_ONLY, UNSAFE, MANUAL_REVIEW
}

// action and observation are monotonic sequences. site is a trusted semantic step,
// independent of transient node IDs. All timestamps use one monotonic clock.
internal data class Step(val jobId: String, val generation: Long, val action: Long, val site: String)

// Only the trusted owner records an actual user confirmation on its own clock.
// Never deserialize a wait or accept a timestamp from a page, model or request.
internal data class Confirmation(val wait: Decision.WaitForOwner, val at: Long)

internal data class Snapshot(
    val step: Step, val state: RunState, val failure: Failure, val effect: Effect,
    val failedAt: Long, val observation: Long, val actionsUsed: Int,
    val confirmation: Confirmation? = null,
    val callsLeft: Int? = null, val remainingMicros: Long? = null, val quoteMicros: Long? = null
)

internal data class Reading(
    val step: Step, val id: Long, val takenAt: Long, val evidence: Evidence, val failedRuleFor: Step? = null
)

internal sealed interface Decision {
    data class Stop(val reason: Halt) : Decision
    // Reference identity distinguishes repeated challenges even on the same step.
    class WaitForOwner(val step: Step, val failedAt: Long, val since: Long) : Decision
    // No executable payload. Both proposals require a new policy decision.
    data class ToPolicy(val reading: Reading, val kind: Kind) : Decision
    enum class Kind { RULE, REPLAN }
}

/** One instance per job generation. Owner supplies authoritative immutable snapshots.
 * readOnly obtains fresh, independently verified evidence for this exact failed step.
 * Neither callback may execute actions. No persistence or cross-engine locking. */
internal class RecoveryEngine(
    private val jobId: String, private val generation: Long, private val deadline: Long, private val maxAge: Long,
    private val actionLimit: Int, private val recoveryLimit: Int,
    private val now: () -> Long, private val owner: () -> Snapshot,
    private val readOnly: (Step) -> Reading?
) {
    private val busy = AtomicBoolean()
    private var terminal: Halt? = null
    private var previous: Step? = null
    private var beforePrevious: Step? = null
    private var lastRead = -1L
    private var pending: Decision.WaitForOwner? = null
    private var lastActions = -1
    private var used = 0
    private var replanned = false

    private fun stop(reason: Halt): Decision.Stop {
        terminal = reason
        return Decision.Stop(reason)
    }

    fun assess(step: Step): Decision {
        if (!busy.compareAndSet(false, true)) return Decision.Stop(Halt.DUPLICATE)
        return try {
            terminal?.let { return Decision.Stop(it) }
            evaluate(step)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            stop(Halt.CANCELLED)
        } catch (_: CancellationException) {
            stop(Halt.CANCELLED)
        } catch (_: Exception) {
            stop(Halt.UNAVAILABLE)
        } finally {
            busy.set(false)
        }
    }

    private fun checkOwner(s: Snapshot, time: Long): Halt? = when {
        s.state == RunState.STOPPED -> Halt.STOPPED
        s.state == RunState.CANCELLED -> Halt.CANCELLED
        s.state != RunState.ACTIVE -> Halt.UNKNOWN
        s.failure == Failure.UNKNOWN -> Halt.MANUAL_REVIEW
        time >= deadline -> Halt.EXPIRED
        time < 0 || s.failedAt < 0 || s.failedAt > time || time - s.failedAt > maxAge -> Halt.STALE_ACTION
        s.actionsUsed < 0 || s.observation < 0 -> Halt.UNKNOWN
        s.actionsUsed >= actionLimit -> Halt.ACTION_LIMIT
        else -> null
    }

    private fun waitForOwner(s: Snapshot, time: Long) =
        Decision.WaitForOwner(s.step, s.failedAt, time).also { pending = it }

    private fun evaluate(step: Step): Decision {
        val s = owner()
        if (jobId.isBlank() || step.jobId != jobId || step != s.step ||
            step.generation != generation || step.action < 0 || step.site.isBlank())
            return Decision.Stop(Halt.STALE_ACTION)
        val start = now()
        checkOwner(s, start)?.let { return stop(it) }
        if (step.action <= (previous?.action ?: -1L)) return Decision.Stop(Halt.DUPLICATE)
        if (s.actionsUsed <= lastActions) return stop(Halt.STALE_ACTION)
        val wait = pending
        var after = s.failedAt
        if (wait != null && (step != wait.step || s.failedAt != wait.failedAt))
            return Decision.Stop(Halt.STALE_ACTION)
        when (s.failure) {
            Failure.UNKNOWN -> return stop(Halt.MANUAL_REVIEW)
            Failure.RATE -> return stop(Halt.RATE)
            Failure.BALANCE -> return stop(Halt.BALANCE)
            Failure.MALFORMED -> return stop(Halt.MALFORMED)
            Failure.TRANSPORT -> return stop(Halt.TRANSPORT)
            Failure.AUTH -> {
                if (wait == null) return waitForOwner(s, start)
                val proof = s.confirmation ?: return wait
                if (proof.wait !== wait || proof.at <= wait.since) return wait
                // Invalidate a future proof so it cannot become valid by waiting.
                if (proof.at > start) return waitForOwner(s, start)
                after = proof.at
            }
            Failure.LOCAL, Failure.RULE_FAILED -> if (wait != null) return wait
        }
        if (s.effect == Effect.SEARCH_SUBMITTED) return stop(Halt.OBSERVE_ONLY)
        if (s.effect != Effect.LOCAL) return stop(Halt.UNSAFE)
        if (used >= recoveryLimit) return stop(Halt.RECOVERY_LIMIT)
        val replan = s.failure == Failure.RULE_FAILED
        if (replan) {
            if (replanned || (s.callsLeft ?: 0) <= 0) return stop(Halt.CALL_LIMIT)
            if (s.quoteMicros == null || s.remainingMicros == null ||
                s.quoteMicros < 0 || s.quoteMicros > s.remainingMicros) return stop(Halt.COST)
            if (previous?.site != step.site) return stop(Halt.UNSAFE)
        } else {
            if (previous?.site == step.site) return stop(Halt.REPEAT)
            if (beforePrevious?.site == step.site) return stop(Halt.CYCLE)
        }

        used++
        val reading = readOnly(step)
        val current = owner()
        val end = now()
        checkOwner(current, end)?.let { return stop(it) }
        if (current != s) return stop(Halt.STALE_ACTION)
        if (reading == null) return stop(Halt.UNAVAILABLE)
        if (reading.step != step || reading.id <= maxOf(lastRead, s.observation) ||
            reading.takenAt !in start..end || reading.takenAt <= after)
            return stop(Halt.STALE_READ)
        if (reading.evidence == Evidence.AUTH_REQUIRED) {
            lastRead = reading.id
            return waitForOwner(s, end)
        }
        if (replan && reading.failedRuleFor != previous) return stop(Halt.UNSAFE)
        val required = if (s.failure == Failure.AUTH) Evidence.AUTHENTICATED else Evidence.CONFIRMED_FAILURE
        if (reading.evidence != required) return stop(Halt.UNKNOWN)

        pending = null
        lastActions = s.actionsUsed
        beforePrevious = previous
        previous = step
        lastRead = reading.id
        replanned = replanned || replan
        return Decision.ToPolicy(reading, if (replan) Decision.Kind.REPLAN else Decision.Kind.RULE)
    }
}
