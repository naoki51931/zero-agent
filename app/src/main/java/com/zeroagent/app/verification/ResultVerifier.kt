package com.zeroagent.app.verification

internal data class Scope(val job: String, val generation: Long, val operation: String, val target: String)

// Identity-bearing handles owned by the executor and observer. Never reconstruct from model data.
internal class Observation(val scope: Scope, val id: String, val at: Long)
internal class Attempt(val before: Observation, val submittedAt: Long, val expiresAt: Long)
internal sealed interface Submission
internal object NotAccepted : Submission
internal class Acceptance(val attempt: Attempt, val at: Long) : Submission

internal enum class Finding { COMPLETED, FAILED }
internal class Evidence(val receipt: Acceptance, val observation: Observation, val finding: Finding)

// Only an independent result adapter may bind an authoritative outcome to these exact handles.
// Read an already captured snapshot. Missing attribution or unavailable source means empty.
internal fun interface ResultSource {
    fun snapshot(): List<Evidence>
}

internal enum class Verdict {
    VERIFIED, FAILED, NOT_ACCEPTED, CANCELLED, EXPIRED, OTHER_JOB, OTHER_OPERATION,
    WRONG_TARGET, SAME_OBSERVATION, STALE, CONFLICT, UNKNOWN, DUPLICATE;

    val successMemoryEligible get() = this == VERIFIED
    val resendAllowed get() = false
}

// One terminal decision per owner, including UNKNOWN. All timestamps share a monotonic clock.
internal class ResultVerifier(
    private val attempt: Attempt,
    private val source: ResultSource,
    private val now: () -> Long
) {
    private var finished = false

    @Synchronized
    fun finish(receipt: Submission?, after: Observation?, cancelled: Boolean): Verdict {
        if (finished) return Verdict.DUPLICATE
        finished = true
        if (cancelled) return Verdict.CANCELLED
        val before = attempt.before
        val expected = before.scope
        if (expected.job.isBlank() || expected.generation < 0 || expected.operation.isBlank() ||
            expected.target.isBlank() || before.id.isBlank() || before.at < 0 ||
            attempt.submittedAt <= before.at || attempt.expiresAt <= attempt.submittedAt
        ) return Verdict.UNKNOWN
        if (now() >= attempt.expiresAt) return Verdict.EXPIRED
        if (receipt === NotAccepted) return Verdict.NOT_ACCEPTED
        if (receipt !is Acceptance) return Verdict.UNKNOWN
        if (receipt.attempt !== attempt) return mismatch(receipt.attempt.before.scope) ?: Verdict.CONFLICT
        if (receipt.at < attempt.submittedAt || receipt.at > now()) return Verdict.STALE
        if (after == null || after.id.isBlank()) return Verdict.UNKNOWN
        mismatch(after.scope)?.let { return it }
        if (after.id == before.id) return Verdict.SAME_OBSERVATION
        if (after.at <= receipt.at || after.at > now()) return Verdict.STALE

        val records = source.snapshot().toList()
        if (now() >= attempt.expiresAt) return Verdict.EXPIRED
        val record = records.singleOrNull()
            ?: return if (records.isEmpty()) Verdict.UNKNOWN else Verdict.CONFLICT
        if (record.receipt !== receipt) {
            return mismatch(record.receipt.attempt.before.scope) ?: Verdict.CONFLICT
        }
        if (record.observation !== after) {
            return mismatch(record.observation.scope) ?: Verdict.STALE
        }
        return when (record.finding) {
            Finding.COMPLETED -> Verdict.VERIFIED
            Finding.FAILED -> Verdict.FAILED
        }
    }

    private fun mismatch(actual: Scope): Verdict? {
        val expected = attempt.before.scope
        return when {
            actual.job != expected.job || actual.generation != expected.generation -> Verdict.OTHER_JOB
            actual.operation != expected.operation -> Verdict.OTHER_OPERATION
            actual.target != expected.target -> Verdict.WRONG_TARGET
            else -> null
        }
    }
}
