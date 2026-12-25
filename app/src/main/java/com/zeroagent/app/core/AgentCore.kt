package com.zeroagent.app.core

import java.util.concurrent.CancellationException

/** In-memory protocol only. Each request is a snapshot for one fake reply. */
internal class AgentCore(private val clock: () -> Long) {
    enum class Route { DEDICATED, GENERIC }
    enum class Effect { LOCAL, EXTERNAL, PAID, GENERATION, UNKNOWN }
    enum class Phase {
        OBSERVE, PLAN, POLICY, READY, SUBMITTED, AFTER, VERIFY, RECORD_CANDIDATE,
        RECOVERY_CANDIDATE, AUTH_WAIT, CHECK_AUTH, PAUSED, STOPPED, CANCELLED,
        UNKNOWN_RESULT, DENIED, LIMIT, EXPIRED, FAILED
    }

    data class Start(
        val job: String, val target: String, val route: Route, val issued: Long,
        val deadline: Long, val maxActions: Int
    )

    data class Request(
        val start: Start, val generation: Long, val requestId: Long,
        val phase: Phase, val since: Long, val expires: Long,
        val observationId: Long = 0, val operationId: Long = 0,
        val plan: Plan? = null, val receiptId: Long? = null,
        val actions: Int = 0, val unresolved: Boolean = false
    )

    sealed interface Input
    private data class Seen(val id: Long, val target: String, val authenticated: Boolean) : Input
    data class Plan(val action: String, val expected: String, val effect: Effect) : Input
    private data class Permit(val until: Long) : Input
    private data object Deny : Input
    private data object Dispatch : Input
    private enum class Receipt : Input { ACCEPTED, NOT_ACCEPTED, UNKNOWN }
    enum class Verdict { VERIFIED, INCOMPLETE, FAILED }
    private data class Evidence(val source: Request, val verdict: Verdict) : Input
    private data object OwnerConfirmed : Input
    private class Fault(cause: Exception) : Input { val cancelled = cause is CancellationException }
    enum class Control : Input { STOP, CANCEL, PAUSE, RESUME, RECOVER, NEXT }

    /** Opaque, non-copyable. Only the issuing endpoint can stamp a response. */
    sealed interface Reply
    private class Bound(
        val owner: AgentCore, val origin: Request, val at: Long, val input: Input
    ) : Reply

    /** Capture at request handoff. Fake producers stand in for trusted adapters. */
    inner class Source(private val origin: Request) {
        init {
            require(origin === snapshot()) { "Capture the endpoint with its live request" }
        }

        private fun issue(input: Input): Reply = Bound(this@AgentCore, origin, clock(), input)

        fun observation(id: Long, target: String, authenticated: Boolean) =
            issue(Seen(id, target, authenticated))
        fun proposal(action: String, expected: String, effect: Effect) =
            issue(Plan(action, expected, effect))
        fun allow(until: Long) = issue(Permit(until))
        fun deny() = issue(Deny)
        fun dispatch() = issue(Dispatch)
        fun accepted() = issue(Receipt.ACCEPTED)
        fun confirmedNotAccepted() = issue(Receipt.NOT_ACCEPTED)
        fun unknown() = issue(Receipt.UNKNOWN)
        fun evidence(source: Request, verdict: Verdict) = issue(Evidence(source, verdict))
        fun ownerConfirmed() = issue(OwnerConfirmed)
        fun fault(cause: Exception) = issue(Fault(cause))
        fun control(command: Control) = issue(command)
    }

    private val started = mutableSetOf<String>()
    private var generation = 0L
    private var serial = 0L
    private var lastTime = 0L
    private var needsAuth = false
    private var current: Request? = null

    @Synchronized fun snapshot(): Request? = current

    @Synchronized fun start(s: Start): Request? {
        val now = clock()
        if (current?.let { !terminal(it.phase) || it.unresolved } == true ||
            s.job.isBlank() || s.target.isBlank() || s.maxActions <= 0 ||
            s.issued !in lastTime..now || now >= s.deadline || !started.add(s.job)
        ) return null
        needsAuth = false
        return publish(Request(s, ++generation, ++serial, Phase.OBSERVE, now, s.deadline))
    }

    private fun terminal(p: Phase) = when (p) {
        Phase.STOPPED, Phase.CANCELLED, Phase.DENIED, Phase.LIMIT,
        Phase.EXPIRED, Phase.FAILED, Phase.UNKNOWN_RESULT -> true
        else -> false
    }

    private fun publish(next: Request): Request {
        current = next
        lastTime = next.since
        return next
    }

    /** Null means rejected. Stop/pause fence the whole generation, even across a racing dispatch. */
    @Synchronized fun accept(r: Request, reply: Reply): Request? {
        if (reply !is Bound || reply.owner !== this || reply.origin !== r) return null
        val input = reply.input
        val at = reply.at
        val c = current ?: return null
        if (r.start != c.start || r.generation != c.generation) return null
        val now = clock()
        fun move(p: Phase, base: Request = c): Request =
            publish(base.copy(phase = p, requestId = ++serial, since = maxOf(now, lastTime)))

        fun fence(p: Phase) = move(p, c.copy(generation = ++generation))
        fun observe(): Request {
            if (c.unresolved) return fence(Phase.UNKNOWN_RESULT)
            if (c.actions >= c.start.maxActions) return fence(Phase.LIMIT)
            return move(Phase.OBSERVE,
                Request(c.start, ++generation, 0, c.phase, now, c.start.deadline,
                    observationId = c.observationId, actions = c.actions))
        }

        if (terminal(c.phase)) return null
        when (input) {
            Control.STOP -> return fence(Phase.STOPPED)
            Control.CANCEL -> return fence(Phase.CANCELLED)
            Control.PAUSE -> return if (c.phase == Phase.PAUSED) null else fence(Phase.PAUSED)
            else -> Unit
        }
        if (r !== c) return null
        if (now < lastTime || now >= c.expires) {
            return fence(if (c.unresolved) Phase.UNKNOWN_RESULT else Phase.EXPIRED)
        }
        if (at !in c.since..now) return null
        if (input is Fault) return fence(when {
            input.cancelled -> Phase.CANCELLED
            c.unresolved -> Phase.UNKNOWN_RESULT
            else -> Phase.FAILED
        })

        return when (c.phase) {
            Phase.OBSERVE, Phase.CHECK_AUTH, Phase.AFTER -> {
                if (input !is Seen || input.target != c.start.target ||
                    input.id <= c.observationId || (c.observationId != 0L && at <= c.since)
                ) return null
                val seen = c.copy(observationId = input.id)
                needsAuth = !input.authenticated
                when {
                    needsAuth && c.unresolved -> move(Phase.UNKNOWN_RESULT, seen)
                    needsAuth -> move(Phase.AUTH_WAIT, seen)
                    c.phase == Phase.AFTER -> move(Phase.VERIFY, seen)
                    else -> move(Phase.PLAN, seen)
                }
            }
            Phase.AUTH_WAIT -> if (input == OwnerConfirmed && at > c.since)
                move(Phase.CHECK_AUTH) else null
            Phase.PLAN -> if (input is Plan && input.action.isNotBlank() && input.expected.isNotBlank())
                move(Phase.POLICY, c.copy(plan = input, operationId = c.requestId)) else null
            Phase.POLICY -> when {
                input == Deny || (input is Permit && c.plan?.effect == Effect.UNKNOWN) -> fence(Phase.DENIED)
                input is Permit && input.until in (now + 1)..c.expires ->
                    move(Phase.READY, c.copy(expires = input.until))
                else -> null
            }
            Phase.READY -> if (input == Dispatch)
                move(Phase.SUBMITTED, c.copy(actions = c.actions + 1, unresolved = true)) else null
            Phase.SUBMITTED -> when (input) {
                Receipt.UNKNOWN -> fence(Phase.UNKNOWN_RESULT)
                Receipt.NOT_ACCEPTED -> move(Phase.RECOVERY_CANDIDATE, c.copy(unresolved = false))
                Receipt.ACCEPTED -> move(Phase.AFTER, c.copy(receiptId = c.requestId))
                else -> null
            }
            Phase.VERIFY -> {
                if (input !is Evidence || input.source !== c) return null
                when {
                    input.verdict == Verdict.VERIFIED ->
                        move(Phase.RECORD_CANDIDATE, c.copy(unresolved = false))
                    input.verdict == Verdict.FAILED && c.plan?.effect == Effect.LOCAL ->
                        move(Phase.RECOVERY_CANDIDATE, c.copy(unresolved = false))
                    else -> fence(Phase.UNKNOWN_RESULT)
                }
            }
            Phase.RECORD_CANDIDATE -> if (input == Control.NEXT) observe() else null
            Phase.RECOVERY_CANDIDATE -> if (input == Control.RECOVER) observe() else null
            Phase.PAUSED -> when {
                input != Control.RESUME -> null
                needsAuth -> fence(Phase.AUTH_WAIT)
                else -> observe()
            }
            else -> null
        }
    }
}
