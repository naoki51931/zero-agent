package com.zeroagent.app.modelgateway

internal enum class Purpose { ANALYSIS, PLAN, SUGGEST, GOAL }
internal enum class Rule { NOT_TRIED, MATCH, DEFINITE_FAILURE, UNKNOWN }
internal enum class Control { ACTIVE, CANCELLED, STOPPED }
internal enum class Charge { NONE, RESERVING, HELD, SETTLING, FINAL, RELEASED, UNCERTAIN }
internal enum class Stage { READY, CHECKING, SENT, ACCEPTED, COMPLETE, REJECTED, UNKNOWN }
internal enum class Fault {
    BINDING, REPLAY, POLICY, RULE, EXPIRED, CLOCK, MODEL, CAPABILITY, PRICE, BUDGET,
    AUTH, CREDIT, RATE, SERVER, HTTP, REDIRECT, DISCONNECTED, IDLE, OVERALL,
    PARTIAL, TRUNCATED, LIMIT, BAD_JSON, INVALID_ACTION, WRONG_RESULT, CONTRADICTION,
    RESERVATION_UNKNOWN, SETTLEMENT_UNKNOWN, STALE, CANCELLED, STOPPED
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
) {
    private val used = java.util.concurrent.atomic.AtomicBoolean()
    fun claim() = used.compareAndSet(false, true)
}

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

// Identity capabilities. Binding is descriptive data, never a receipt.
internal class Reservation(val key: Binding, val maximum: Long, private val owner: Any = Any()) {
    private val decision = java.util.concurrent.atomic.AtomicReference<Any>()
    fun commit(authority: Any, proof: Any) {
        check(authority === owner && decision.compareAndSet(null, proof))
    }
    fun owns(proof: Any) = decision.get() === proof
}
internal class Dispatch(val reservation: Reservation)
internal sealed interface Settlement {
    val reservation: Reservation
    class Unsent(override val reservation: Reservation) : Settlement
    class Bill(val dispatch: Dispatch, val actual: Long) : Settlement {
        override val reservation = dispatch.reservation
    }
}

internal sealed interface Receipt<out T> {
    class Confirmed<T>(val proof: T) : Receipt<T>
    class Rejected<T>(val proof: T, val reason: Fault) : Receipt<T>
    object Unknown : Receipt<Nothing>
}

internal interface Transport {
    fun enqueue(dispatch: Dispatch, input: Input, tokens: Int)
    fun cancel(dispatch: Dispatch)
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
    val fault: Fault? = null, val billingFault: Fault? = null, val advice: Advice? = null
) {
    override fun toString() = "Gateway($stage,$control,$charge,$accepted,$fault)"
}

internal interface Budget {
    // One atomic write per reservation. Only the ledger's own final bill may debit it.
    fun reserve(order: Reservation): Receipt<Reservation>
    fun settle(proof: Settlement): Receipt<Settlement>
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

    private val lock = Any()
    private val owner = Any()
    private var dispatched: Dispatch? = null
    private var settlementAttempted = false

    // All helpers ending in Locked are pure local transitions.
    private fun failLocked(reason: Fault): Status {
        state = state.copy(stage = if (dispatched != null) Stage.UNKNOWN else Stage.REJECTED,
            fault = reason, advice = null)
        return state
    }

    private fun reject(reason: Fault) = synchronized(lock) {
        if (state.stage == Stage.CHECKING) failLocked(reason) else state
    }

    private fun sample(): Long? = try { clock.now() } catch (_: Exception) { null }

    private fun timeFaultLocked(now: Long?): Fault? = when {
        now == null || now < last -> Fault.CLOCK
        now >= key.deadline -> if (pending) Fault.OVERALL else Fault.EXPIRED
        pending && now - activity >= grant.idle -> Fault.IDLE
        else -> { last = now; null }
    }

    fun start(request: Binding, input: Input): Status {
        synchronized(lock) {
            if (state.stage != Stage.READY) return state.copy(fault = Fault.REPLAY, advice = null)
            if (!grant.claim()) return failLocked(Fault.REPLAY)
            state = state.copy(stage = Stage.CHECKING)
        }
        val s = key.scope
        if (request !== key || input !== grant.input ||
            listOf(s.job, s.generation, s.operation, s.observation, key.request, key.permit, key.reservation).any { it <= 0 }
        ) return reject(Fault.BINDING)
        if (!grant.allowed || (input.image != null && !grant.allowImage) ||
            grant.tokens <= 0 || grant.idle <= 0 || grant.maxCost <= 0
        ) return reject(Fault.POLICY)
        if (key.purpose == Purpose.SUGGEST && grant.rule != Rule.DEFINITE_FAILURE) return reject(Fault.RULE)
        if (key.model != grant.selected || !MODEL.matches(key.model)) return reject(Fault.MODEL)
        val first = sample()
        synchronized(lock) {
            if (state.stage != Stage.CHECKING) return state
            timeFaultLocked(first)?.let { return failLocked(it) }
        }
        val model = runCatching { catalog.lookup(key.model) }.getOrNull() ?: return reject(Fault.MODEL)
        if (model.model != key.model || !model.active) return reject(Fault.MODEL)
        val price = runCatching { catalog.quote(grant) }.getOrNull() ?: return reject(Fault.PRICE)
        val now = sample() ?: return reject(Fault.CLOCK)
        if (!model.trusted || model.observed !in 0..now || now >= model.validUntil ||
            !model.structured || model.tokenLimit < grant.tokens || (input.image != null && !model.vision)
        ) return reject(Fault.CAPABILITY)
        if (!price.trusted || price.grant !== grant || price.until <= now ||
            price.maximum !in 1..grant.maxCost
        ) return reject(Fault.PRICE)
        val order = Reservation(key, price.maximum, owner)
        synchronized(lock) {
            if (state.stage != Stage.CHECKING) return state
            timeFaultLocked(now)?.let { return failLocked(it) }
            state = state.copy(charge = Charge.RESERVING, units = order.maximum)
        }
        val receipt = try { budget.reserve(order) } catch (_: Exception) { Receipt.Unknown }
        val confirmed = receipt is Receipt.Confirmed && receipt.proof === order
        synchronized(lock) {
            if (state.charge == Charge.UNCERTAIN) return state
            if (!confirmed) {
                val denial = if (receipt is Receipt.Rejected && receipt.proof === order) receipt.reason else null
                val fault = denial ?: Fault.RESERVATION_UNKNOWN
                state = state.copy(charge = if (denial != null) Charge.NONE else Charge.UNCERTAIN,
                    units = if (denial != null) 0 else order.maximum, billingFault = fault)
                return if (state.stage == Stage.CHECKING) failLocked(fault) else state
            }
            state = state.copy(charge = Charge.HELD)
        }

        val tick = if (status().stage == Stage.CHECKING) sample() else null
        val ticket = synchronized(lock) {
            if (state.stage != Stage.CHECKING) null else {
                val problem = timeFaultLocked(tick) ?: when {
                    last >= model.validUntil -> Fault.CAPABILITY
                    last >= price.until -> Fault.PRICE
                    else -> null
                }
                if (problem != null) {
                    failLocked(problem)
                    null
                } else {
                    // Irrevocable local dispatch point. Later cancellation cannot prove non-delivery.
                    activity = last
                    state = state.copy(stage = Stage.SENT)
                    Dispatch(order).also { order.commit(owner, it); dispatched = it }
                }
            }
        }
        if (ticket == null) {
            finish(Settlement.Unsent(order).also { order.commit(owner, it) })
            return status()
        }
        try {
            transport.enqueue(ticket, input, grant.tokens)
        } catch (_: Exception) {
            synchronized(lock) { if (pending) failLocked(Fault.DISCONNECTED) }
        }
        return status()
    }

    /** Snapshot never calls a port. The owner drives poll or signals an independent timeout. */
    fun status(): Status = synchronized(lock) { state }
    fun poll(): Status = timed(null, null)

    private fun cancelAsync(ticket: Dispatch?) {
        if (ticket == null) return
        // At most one best-effort notification per gateway, even for a stuck port.
        kotlin.concurrent.thread(isDaemon = true) {
            try { transport.cancel(ticket) } catch (_: Exception) { /* delivery still unknown */ }
        }
    }

    fun invalidate(reason: Fault): Status {
        require(reason in listOf(Fault.STALE, Fault.CANCELLED, Fault.STOPPED, Fault.OVERALL))
        val ticket = synchronized(lock) {
            val cancel = if (pending) dispatched else null
            if (reason == Fault.OVERALL) {
                state = when (state.charge) {
                    Charge.RESERVING -> state.copy(charge = Charge.UNCERTAIN, billingFault = Fault.RESERVATION_UNKNOWN)
                    Charge.SETTLING -> state.copy(charge = Charge.UNCERTAIN, billingFault = Fault.SETTLEMENT_UNKNOWN)
                    else -> state
                }
            }
            if (state.control == Control.STOPPED) return state
            if (state.stage == Stage.READY || state.stage == Stage.CHECKING ||
                pending || state.stage == Stage.COMPLETE) failLocked(reason)
            if (reason == Fault.CANCELLED || reason == Fault.STOPPED) state = state.copy(
                control = if (reason == Fault.STOPPED) Control.STOPPED else Control.CANCELLED
            )
            cancel
        }
        cancelAsync(ticket)
        return status()
    }

    // One attempt only. A rejected or ambiguous settlement requires independent reconciliation.
    fun settle(bill: Settlement.Bill): Boolean = finish(bill)

    private fun finish(proof: Settlement): Boolean {
        synchronized(lock) {
            if (state.charge != Charge.HELD || settlementAttempted) return false
            when (proof) {
                is Settlement.Bill -> if (proof.dispatch !== dispatched ||
                    proof.actual !in 0..state.units) return false
                is Settlement.Unsent -> if (dispatched != null || state.stage != Stage.REJECTED) return false
            }
            settlementAttempted = true
            state = state.copy(charge = Charge.SETTLING)
        }
        val result = try { budget.settle(proof) } catch (_: Exception) { Receipt.Unknown }
        return synchronized(lock) {
            if (state.charge == Charge.UNCERTAIN) return false
            when {
                result is Receipt.Confirmed && result.proof === proof -> {
                    state = if (proof is Settlement.Bill) state.copy(charge = Charge.FINAL, units = proof.actual)
                        else state.copy(charge = Charge.RELEASED, units = 0)
                    true
                }
                result is Receipt.Rejected && result.proof === proof -> {
                    state = state.copy(charge = Charge.HELD, billingFault = result.reason)
                    false
                }
                else -> {
                    state = state.copy(charge = Charge.UNCERTAIN, billingFault = Fault.SETTLEMENT_UNKNOWN)
                    false
                }
            }
        }
    }

    fun receive(ticket: Dispatch, event: Event): Status = timed(ticket, event)

    private fun timed(ticket: Dispatch?, event: Event?): Status {
        val snapshot = synchronized(lock) {
            if (event != null && (!pending || ticket !== dispatched))
                return state.copy(fault = Fault.STALE, advice = null)
            if (!pending && state.stage != Stage.COMPLETE) return state
            state.stage
        }
        val now = sample()
        var cancel: Dispatch? = null
        val result = synchronized(lock) {
            if (state.stage != snapshot) return state.copy(fault = Fault.STALE, advice = null)
            val fault = timeFaultLocked(now)
            if (fault != null) {
                if (pending) cancel = dispatched
                failLocked(fault)
            } else if (event == null) state else applyLocked(event, last)
        }
        cancelAsync(cancel)
        return result
    }

    private fun applyLocked(event: Event, now: Long): Status {
        when (event) {
            Event.Lost -> return failLocked(Fault.DISCONNECTED)
            Event.Partial -> return failLocked(Fault.PARTIAL)
            Event.Truncated -> return failLocked(Fault.TRUNCATED)
            is Event.Headers -> {
                if (state.accepted) return failLocked(Fault.CONTRADICTION)
                when (event.code) {
                    206 -> return failLocked(Fault.PARTIAL)
                    in 200..299 -> state = state.copy(stage = Stage.ACCEPTED, accepted = true)
                    in 300..399 -> return failLocked(Fault.REDIRECT)
                    401, 403 -> return failLocked(Fault.AUTH)
                    402 -> return failLocked(Fault.CREDIT)
                    429 -> return failLocked(Fault.RATE)
                    in 500..599 -> return failLocked(Fault.SERVER)
                    else -> return failLocked(Fault.HTTP)
                }
            }
            is Event.Progress -> {
                if (!state.accepted || event.totalBytes <= bytes) return failLocked(Fault.CONTRADICTION)
                if (event.totalBytes > MAX_BYTES) return failLocked(Fault.LIMIT)
                bytes = event.totalBytes
            }
            is Event.End -> {
                if (!state.accepted) return failLocked(Fault.CONTRADICTION)
                if (event.tokens !in 1..grant.tokens || event.body.length > MAX_BYTES ||
                    event.body.toByteArray().size > MAX_BYTES
                ) return failLocked(Fault.LIMIT)
                if (event.body.toByteArray().size < bytes) return failLocked(Fault.PARTIAL)
                return decode(event.body)
            }
        }
        activity = now
        return state
    }

    // Deliberately narrow fixture JSON subset: one canonical string field, no escapes.
    private fun decode(body: String): Status {
        val (field, value) = OBJECT.matchEntire(body)?.destructured ?: return failLocked(Fault.BAD_JSON)
        if (field != key.purpose.name || value.isBlank()) return failLocked(Fault.WRONG_RESULT)
        val advice = when (key.purpose) {
            Purpose.ANALYSIS -> Advice.Analysis(value)
            Purpose.PLAN -> Advice.Plan(value)
            Purpose.GOAL -> {
                val claim = value.toBooleanStrictOrNull() ?: return failLocked(Fault.WRONG_RESULT)
                if (grant.expectedGoal != null && grant.expectedGoal != claim) return failLocked(Fault.CONTRADICTION)
                Advice.GoalClaim(claim)
            }
            Purpose.SUGGEST -> candidate(value) ?: return failLocked(Fault.INVALID_ACTION)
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
