package com.zeroagent.app.modelgateway

internal enum class Purpose { ANALYSIS, PLAN, SUGGEST, GOAL }
internal enum class Rule { NOT_TRIED, MATCH, DEFINITE_FAILURE, UNKNOWN }
internal enum class Control { ACTIVE, CANCELLED, STOPPED }
internal enum class Charge { NONE, HELD, FINAL }
internal enum class Stage { READY, SENT, ACCEPTED, COMPLETE, REJECTED, UNKNOWN }
internal enum class Fault {
    BINDING, REPLAY, POLICY, RULE, EXPIRED, CLOCK, MODEL, CAPABILITY, PRICE, BUDGET,
    AUTH, CREDIT, RATE, SERVER, HTTP, REDIRECT, DISCONNECTED, IDLE, OVERALL,
    PARTIAL, TRUNCATED, LIMIT, BAD_JSON, INVALID_ACTION, WRONG_RESULT, CONTRADICTION,
    STALE, CANCELLED, STOPPED
}

internal data class Scope(val job: Long, val generation: Long, val operation: Long, val observation: Long)
internal data class Binding(
    val scope: Scope, val purpose: Purpose, val model: String, val request: Long,
    val reservation: Long, val permit: Long, val deadline: Long
)

// Opaque, immutable fixture data. No instructions are interpreted as policy.
internal class Input(val screen: String, val memory: String, val prompt: String, val image: String? = null)
internal data class Target(
    val id: Long, val visible: Boolean, val clickable: Boolean, val editable: Boolean,
    val safe: Boolean, val approvedSearch: String? = null
) {
    override fun toString() = "Target"
}

// Issued by the trusted owner, never deserialized from a model response.
internal class Grant(
    val key: Binding, val input: Input, val selected: String, val allowed: Boolean,
    val allowImage: Boolean, val maxCost: Long, val tokens: Int, val idle: Long,
    val rule: Rule = Rule.NOT_TRIED, val target: Target? = null, val expectedGoal: Boolean? = null
)

internal data class Evidence(
    val model: String, val active: Boolean, val trusted: Boolean, val observed: Long,
    val validUntil: Long, val structured: Boolean, val vision: Boolean, val tokenLimit: Int
)

// Guaranteed total upper bound (including input, image and output) in fixture micro-units.
internal class Quote(val grant: Grant, val maximum: Long, val until: Long, val trusted: Boolean)
internal interface Catalog {
    fun lookup(id: String): Evidence?
    fun quote(grant: Grant): Quote?
}
internal fun interface Clock { fun now(): Long }

// Nonblocking single enqueue, no redirect or retry. All ports are local fakes in this contract.
internal interface Transport {
    fun enqueue(key: Binding, input: Input, tokens: Int)
    fun cancel(key: Binding)
}

internal sealed interface Advice {
    data class Analysis(val description: String) : Advice { override fun toString() = "Analysis" }
    data class Plan(val draft: String) : Advice { override fun toString() = "Plan" }
    data class Click(val target: Long) : Advice
    data class Fill(val target: Long) : Advice // Value stays with the owner.
    object None : Advice
    data class GoalClaim(val claimed: Boolean) : Advice
}

internal sealed interface Event {
    data class Headers(val code: Int) : Event
    data class Progress(val totalBytes: Int) : Event
    object Lost : Event
    object Partial : Event
    object Truncated : Event
    class End(val body: String, val tokens: Int) : Event
}

internal data class Status(
    val stage: Stage = Stage.READY, val control: Control = Control.ACTIVE,
    val charge: Charge = Charge.NONE, val units: Long = 0, val accepted: Boolean = false,
    val fault: Fault? = null, val advice: Advice? = null
) {
    override fun toString() = "Gateway($stage,$control,$charge,$accepted,$fault)"
}

internal interface Budget {
    // Atomic across calls. Never recycle IDs, even after settlement.
    fun reserve(key: Binding, maximum: Long): Fault?
    fun settle(key: Binding, actual: Long): Boolean
}

/** One instance per trusted grant. Owner invalidates on observation, policy or selection change. */
internal class ModelGateway(
    private val grant: Grant, private val clock: Clock, private val catalog: Catalog,
    private val budget: Budget, private val transport: Transport
) {
    private val key = grant.key
    private var state = Status()
    private var last = 0L
    private var activity = 0L
    private var bytes = 0
    private val pending get() = state.stage == Stage.SENT || state.stage == Stage.ACCEPTED

    private fun fail(reason: Fault): Status {
        val sent = state.stage != Stage.READY && state.stage != Stage.REJECTED
        state = state.copy(stage = if (sent) Stage.UNKNOWN else Stage.REJECTED, fault = reason, advice = null)
        return state
    }

    private fun checkTime(): Long? {
        val now = clock.now()
        val problem = when {
            now < last -> Fault.CLOCK
            now >= key.deadline -> if (pending) Fault.OVERALL else Fault.EXPIRED
            pending && now - activity >= grant.idle -> Fault.IDLE
            else -> null
        }
        if (problem != null) {
            val cancel = pending
            fail(problem)
            if (cancel) runCatching { transport.cancel(key) }
            return null
        }
        last = now
        return now
    }

    @Synchronized fun start(request: Binding, input: Input): Status {
        if (state.stage != Stage.READY) return state.copy(fault = Fault.REPLAY, advice = null)
        val s = key.scope
        if (request != key || input !== grant.input ||
            listOf(s.job, s.generation, s.operation, s.observation, key.request, key.permit, key.reservation).any { it <= 0 }
        ) return fail(Fault.BINDING)
        if (!grant.allowed || (input.image != null && !grant.allowImage) ||
            grant.tokens <= 0 || grant.idle <= 0 || grant.maxCost <= 0
        ) return fail(Fault.POLICY)
        if (key.purpose == Purpose.SUGGEST && grant.rule != Rule.DEFINITE_FAILURE) return fail(Fault.RULE)
        if (key.model != grant.selected || !MODEL.matches(key.model)) return fail(Fault.MODEL)
        checkTime() ?: return state
        val model = runCatching { catalog.lookup(key.model) }.getOrNull() ?: return fail(Fault.MODEL)
        if (model.model != key.model || !model.active) return fail(Fault.MODEL)
        val price = runCatching { catalog.quote(grant) }.getOrNull() ?: return fail(Fault.PRICE)
        val now = checkTime() ?: return state
        if (!model.trusted || model.observed !in 0..now || now >= model.validUntil ||
            !model.structured || model.tokenLimit < grant.tokens || (input.image != null && !model.vision)
        ) return fail(Fault.CAPABILITY)
        if (!price.trusted || price.grant !== grant || price.until <= now ||
            price.maximum !in 1..grant.maxCost
        ) return fail(Fault.PRICE)
        if (state.stage != Stage.READY) return state
        budget.reserve(key, price.maximum)?.let { return fail(it) }
        // No transport handoff yet. A reservation wait cannot count as network inactivity.
        val dispatch = checkTime()
        if (state.stage != Stage.READY || dispatch == null ||
            dispatch >= model.validUntil || dispatch >= price.until
        ) {
            if (!budget.settle(key, 0)) state = state.copy(charge = Charge.HELD, units = price.maximum)
            if (state.stage != Stage.READY || dispatch == null) return state
            return fail(if (dispatch >= model.validUntil) Fault.CAPABILITY else Fault.PRICE)
        }
        state = Status(Stage.SENT, charge = Charge.HELD, units = price.maximum)
        activity = dispatch
        try {
            transport.enqueue(key, input, grant.tokens)
        } catch (_: Exception) {
            return fail(Fault.DISCONNECTED)
        }
        return state
    }

    @Synchronized fun status(): Status {
        if (pending || state.stage == Stage.COMPLETE) checkTime()
        return state
    }

    @Synchronized fun invalidate(reason: Fault): Status {
        require(reason == Fault.STALE || reason == Fault.CANCELLED || reason == Fault.STOPPED)
        val cancel = pending
        if (state.control == Control.STOPPED) return state
        if (state.stage == Stage.READY || pending || state.stage == Stage.COMPLETE) fail(reason)
        if (reason != Fault.STALE) state = state.copy(
            control = if (reason == Fault.STOPPED) Control.STOPPED else Control.CANCELLED
        )
        if (cancel) runCatching { transport.cancel(key) }
        return state
    }

    // Only the trusted billing port may report final charges, independently of completion.
    @Synchronized fun settle(binding: Binding, actual: Long): Boolean {
        if (binding != key || state.charge != Charge.HELD || actual !in 0..state.units ||
            !budget.settle(key, actual)
        ) return false
        state = state.copy(charge = Charge.FINAL, units = actual)
        return true
    }

    @Synchronized fun receive(binding: Binding, event: Event): Status {
        if (!pending) return state.copy(fault = Fault.STALE, advice = null)
        val now = checkTime() ?: return state
        if (binding != key) return fail(Fault.STALE)
        when (event) {
            Event.Lost -> return fail(Fault.DISCONNECTED)
            Event.Partial -> return fail(Fault.PARTIAL)
            Event.Truncated -> return fail(Fault.TRUNCATED)
            is Event.Headers -> {
                if (state.accepted) return fail(Fault.CONTRADICTION)
                when (event.code) {
                    206 -> return fail(Fault.PARTIAL)
                    in 200..299 -> state = state.copy(stage = Stage.ACCEPTED, accepted = true)
                    in 300..399 -> return fail(Fault.REDIRECT)
                    401, 403 -> return fail(Fault.AUTH)
                    402 -> return fail(Fault.CREDIT)
                    429 -> return fail(Fault.RATE)
                    in 500..599 -> return fail(Fault.SERVER)
                    else -> return fail(Fault.HTTP)
                }
            }
            is Event.Progress -> {
                if (!state.accepted || event.totalBytes <= bytes) return fail(Fault.CONTRADICTION)
                if (event.totalBytes > MAX_BYTES) return fail(Fault.LIMIT)
                bytes = event.totalBytes
            }
            is Event.End -> {
                if (!state.accepted) return fail(Fault.CONTRADICTION)
                if (event.tokens !in 1..grant.tokens || event.body.length > MAX_BYTES ||
                    event.body.toByteArray().size > MAX_BYTES
                ) return fail(Fault.LIMIT)
                if (event.body.toByteArray().size < bytes) return fail(Fault.PARTIAL)
                return decode(event.body)
            }
        }
        activity = now
        return state
    }

    // Deliberately narrow fixture JSON subset: one canonical string field, no escapes.
    private fun decode(body: String): Status {
        val (field, value) = OBJECT.matchEntire(body)?.destructured ?: return fail(Fault.BAD_JSON)
        if (field != key.purpose.name || value.isBlank()) return fail(Fault.WRONG_RESULT)
        val advice = when (key.purpose) {
            Purpose.ANALYSIS -> Advice.Analysis(value)
            Purpose.PLAN -> Advice.Plan(value)
            Purpose.GOAL -> {
                val claim = value.toBooleanStrictOrNull() ?: return fail(Fault.WRONG_RESULT)
                if (grant.expectedGoal != null && grant.expectedGoal != claim) return fail(Fault.CONTRADICTION)
                Advice.GoalClaim(claim)
            }
            Purpose.SUGGEST -> candidate(value) ?: return fail(Fault.INVALID_ACTION)
        }
        state = state.copy(stage = Stage.COMPLETE, advice = advice)
        return state
    }

    private fun candidate(value: String): Advice? {
        if (value == "none") return Advice.None
        val target = grant.target ?: return null
        if (!target.safe || !target.visible || target.id <= 0) return null
        return when {
            value == "click:${target.id}" && target.clickable -> Advice.Click(target.id)
            value == "fill:${target.id}" && target.editable &&
                !target.approvedSearch.isNullOrBlank() && target.approvedSearch.length <= 300 -> Advice.Fill(target.id)
            else -> null
        }
    }

    private companion object {
        const val MAX_BYTES = 8192
        val MODEL = Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+")
        val OBJECT = Regex("""\{"([A-Z]+)":"([^"\\\x00-\x1f]*)"}""")
    }
}
