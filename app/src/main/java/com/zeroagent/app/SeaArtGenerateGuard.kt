package com.zeroagent.app

/** Veto only. The existing scan still determines the action and its coordinates. */
internal object SeaArtGenerateGuard {
    data class Evidence<T : Any>(
        val source: T, val label: String, val bounds: String,
        val owner: T?, val ownerLabel: String?, val ownerBounds: String?,
        val usable: Boolean, val clickable: Boolean
    )

    fun <T : Any> allows(evidence: List<Evidence<T>>, selected: T?): Boolean {
        val owner = evidence.firstOrNull()?.owner ?: return false
        return (selected == null || selected == owner) &&
            evidence.all { it.usable && it.owner == owner && (selected == null || it.clickable) }
    }

    fun <T : Any> unchanged(before: List<Evidence<T>>, read: (T) -> Evidence<T>?): Boolean =
        before.isNotEmpty() && before.all { read(it.source) == it }

    enum class Submission { PREFLIGHT_REJECTED, NOT_COMMITTED, LOCKED, UNKNOWN, ACCEPTED }

    fun submit(
        step: SeaArtIrreversibleStep,
        vararg writes: Pair<String, String>,
        valid: () -> Boolean,
        dispatch: () -> Boolean
    ): Submission {
        if (!valid()) return Submission.PREFLIGHT_REJECTED
        var attempted = false
        val accepted = step.run(
            setOf("awaiting_generate"), "generation_submission_unknown", "awaiting_download", *writes
        ) {
            // After persistence a crash is indistinguishable from a lost response.
            if (!valid()) return@run false
            attempted = true
            dispatch()
        }
        return when {
            accepted == null -> Submission.NOT_COMMITTED
            !attempted -> Submission.LOCKED
            accepted -> Submission.ACCEPTED
            else -> Submission.UNKNOWN
        }
    }
}
