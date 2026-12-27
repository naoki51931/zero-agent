package com.zeroagent.app

/** Persists a no-retry state before dispatch; accepting the action is not proof of its result. */
internal class SeaArtIrreversibleStep(
    private val readState: () -> String,
    private val persist: (Array<out Pair<String, String>>) -> Boolean,
    private val accept: (String) -> Unit
) {
    fun run(
        expected: Set<String>, pending: String, accepted: String,
        vararg evidence: Pair<String, String>, dispatch: () -> Boolean
    ): Boolean? {
        // A generation or download intent never owns a copy reservation.
        if (evidence.any { it.first == "seaartImportReservation" } || readState() !in expected) return null
        val writes = (evidence.asList() + ("seaartPendingState" to pending)).toTypedArray()
        if (!persist(writes) || readState() != pending) return null
        return dispatch().also { if (it) accept(accepted) }
    }
}
