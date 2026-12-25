package com.zeroagent.app

/** Test-only. Integer micro-units, no rounding or implicit conversion. */
internal data class Charge(val currency: String, val units: Long) {
    init {
        require(currency in setOf("USD", "JPY") && units >= 0)
    }

    companion object {
        fun parse(currency: String, raw: Any?): Charge? {
            if (raw !is String || !raw.matches(Regex("0|[1-9][0-9]{0,18}"))) return null
            return raw.toLongOrNull()?.let { Charge(currency, it) }
        }
    }
}

/** Synthetic evidence only. No production issuer or trusted receipt source exists here. */
internal class TaskChargeContract(private val tick: () -> Long) {
    class Task(val limit: Charge)
    class Quote(
        val task: Task, val payload: String, val maximum: Charge,
        val expires: Long, val guaranteed: Boolean
    )
    data class State(val spent: Long, val held: Long, val blocked: Boolean)

    private var current: Task? = null
    private var state = State(0, 0, false)
    private val pending = mutableSetOf<Quote>()
    private val used = mutableSetOf<Quote>()

    @Synchronized fun snapshot() = state

    // One owner across task changes. An outstanding zero reservation also counts.
    @Synchronized fun start(limit: Charge): Task? {
        if (state.blocked || pending.isNotEmpty()) return null
        state = State(0, 0, false)
        used.clear()
        return Task(limit).also { current = it }
    }

    // Dispatch commitment. No release after this point without definitive accounting.
    @Synchronized fun admit(task: Task, payload: String, quote: Quote?): Boolean {
        if (current !== task || state.blocked || quote == null || quote.task !== task ||
            !quote.guaranteed || quote.payload != payload || tick() >= quote.expires ||
            quote.maximum.currency != task.limit.currency || quote in used) return false
        val amount = quote.maximum.units
        if (amount > task.limit.units - state.spent - state.held) return false
        used.add(quote)
        pending.add(quote)
        state = state.copy(held = state.held + amount)
        return true
    }

    @Synchronized fun finish(quote: Quote, receipt: Charge?): Boolean {
        if (!pending.remove(quote)) return false
        if (receipt == null || receipt.currency != quote.maximum.currency ||
            receipt.units > quote.maximum.units) {
            // Quarantine permanently in this fixture. Late callbacks cannot clear the hold.
            state = state.copy(blocked = true)
            return false
        }
        state = State(state.spent + receipt.units, state.held - quote.maximum.units, state.blocked)
        return true
    }
}
