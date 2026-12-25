package com.zeroagent.app.verification

internal data class Scope(val job: String, val generation: Long, val operation: String, val target: String)

// Identity-bearing handles owned by the executor and observer. Never reconstruct from model data.
internal class Observation(val scope: Scope, val id: String, val at: Long)
internal class Attempt(val before: Observation, val submittedAt: Long, val expiresAt: Long)
internal sealed class Submission(val attempt: Attempt, val at: Long)
internal class NotAccepted(attempt: Attempt, at: Long) : Submission(attempt, at)
internal class Acceptance(attempt: Attempt, at: Long) : Submission(attempt, at)

// A coherent live snapshot from the owner. Cancellation must be sticky for this generation.
internal class OwnerState(val scope: Scope, val cancelled: Boolean)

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
    private val ownerState: () -> OwnerState?,
    private val now: () -> Long
) {
    private val claimed = java.util.concurrent.atomic.AtomicBoolean()

    fun finish(receipt: Submission?, after: Observation?): Verdict {
        if (!claimed.compareAndSet(false, true)) return Verdict.DUPLICATE
        return try {
            invalidation() ?: run {
                val decision = evaluate(receipt, after)
                // A final sample cannot make a later memory write atomic with owner changes.
                invalidation() ?: decision
            }
        } catch (_: java.util.concurrent.CancellationException) {
            Verdict.CANCELLED
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            Verdict.CANCELLED
        } catch (_: Exception) {
            Verdict.UNKNOWN
        }
    }

    private fun invalidation(): Verdict? {
        val state = ownerState() ?: return Verdict.UNKNOWN
        if (state.cancelled) return Verdict.CANCELLED
        mismatch(state.scope)?.let { return it }
        return if (now() >= attempt.expiresAt) Verdict.EXPIRED else null
    }

    private fun evaluate(receipt: Submission?, after: Observation?): Verdict {
        val before = attempt.before
        val expected = before.scope
        if (expected.job.isBlank() || expected.generation < 0 || expected.operation.isBlank() ||
            expected.target.isBlank() || before.id.isBlank() || before.at < 0 ||
            attempt.submittedAt <= before.at || attempt.expiresAt <= attempt.submittedAt
        ) return Verdict.UNKNOWN
        if (receipt == null) return Verdict.UNKNOWN
        if (receipt.attempt !== attempt) return mismatch(receipt.attempt.before.scope) ?: Verdict.CONFLICT
        if (receipt.at < attempt.submittedAt || receipt.at > now()) return Verdict.STALE
        if (receipt is NotAccepted) return Verdict.NOT_ACCEPTED
        if (after == null || after.id.isBlank()) return Verdict.UNKNOWN
        mismatch(after.scope)?.let { return it }
        if (after.id == before.id) return Verdict.SAME_OBSERVATION
        if (after.at <= receipt.at || after.at > now()) return Verdict.STALE

        val records = try {
            source.snapshot().toList()
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (_: Exception) {
            return Verdict.UNKNOWN
        }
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
