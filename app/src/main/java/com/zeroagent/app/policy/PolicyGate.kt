package com.zeroagent.app.policy

internal enum class Risk { LOCAL_FILL, AUTH, PAYMENT, EXTERNAL, UNKNOWN }
internal enum class Purpose { SEARCH, OTHER }
internal enum class Decision { ALLOW_ONCE, DENY }

internal data class Scope(
    val job: String,
    val generation: Long,
    val observation: String,
    val operation: String,
    val target: String,
    val value: String,
    val purpose: Purpose,
    val risk: Risk,
    val expiresAt: Long
)

// Untrusted inputs. Neither carries authority.
internal data class FillProposal(val scope: Scope)
internal data class Observation(val id: String, val candidates: List<String>)

// Adapter-only capabilities. Never deserialize these or expose constructors to model tools.
// A fresh binding represents one uniquely resolved, focused, editable field in the foreground.
// The observer must invalidate it on any change, ambiguity or loss of continuity.
internal class FieldBinding(val observation: String, val target: String, val risk: Risk)
internal class ConfirmedIntent(val scope: Scope, val field: FieldBinding)

// One lifecycle owner per job generation. All times use the same monotonic clock.
internal class PolicyGate(
    private val intent: ConfirmedIntent?,
    private val now: () -> Long
) {
    class Approval private constructor(val scope: Scope, val field: FieldBinding) {
        companion object {
            // Called only by the trusted UI after explicit review of the full scope.
            internal fun confirmed(scope: Scope, field: FieldBinding) = Approval(scope, field)
        }

        private var spent = false

        @Synchronized
        fun consume(): Boolean {
            if (spent) return false
            spent = true
            return true
        }
    }

    private var closed = intent == null
    private var active: Approval? = null

    // UI event. A replacement permanently retires the previous approval.
    @Synchronized
    fun replaceApproval(next: Approval?) {
        if (closed || next === active) return
        active?.consume()
        active = next
    }

    // Stop, cancellation, generation change or observation invalidation is terminal.
    @Synchronized
    fun invalidate() {
        active?.consume()
        active = null
        closed = true
    }

    @Synchronized
    fun decide(
        proposal: FillProposal,
        observed: Observation,
        current: FieldBinding?,
        approval: Approval?
    ): Decision {
        if (closed || intent == null) return Decision.DENY
        val s = intent.scope
        val field = intent.field
        if (current !== field || observed.id != s.observation ||
            field.observation != s.observation || field.target != s.target ||
            observed.candidates.count { it == s.target } != 1 ||
            now() !in 0L until s.expiresAt
        ) {
            invalidate()
            return Decision.DENY
        }
        if (approval == null || approval !== active || approval.field !== field ||
            approval.scope != s || proposal.scope != s ||
            s.job.isBlank() || s.operation.isBlank() || s.generation < 0 ||
            s.observation.isBlank() || s.target.isBlank() ||
            s.value.isBlank() || s.value.length > 300 ||
            s.purpose != Purpose.SEARCH || s.risk != Risk.LOCAL_FILL ||
            field.risk != Risk.LOCAL_FILL || !approval.consume()
        ) return Decision.DENY

        closed = true
        active = null
        return Decision.ALLOW_ONCE
    }
}
