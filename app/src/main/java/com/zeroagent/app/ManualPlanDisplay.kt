package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Main thread only. Leaving the screen revokes UI delivery, not the underlying request. */
internal class ManualPlanDisplay {
    private var pending: Any? = null

    fun leave(): Boolean {
        val wasWaiting = pending != null
        pending = null
        return wasWaiting
    }

    suspend fun request(
        load: suspend () -> String,
        failed: () -> Unit,
        show: (String) -> Unit
    ) {
        val ticket = Any()
        pending = ticket
        try {
            val plan = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (pending !== ticket) return
            if (plan.isNullOrBlank()) failed() else show(plan)
        } finally {
            if (pending === ticket) pending = null
        }
    }
}

// Called only on delivery of the current successful plan. Compare the untrimmed draft.
internal fun shouldClearFollowup(submitted: String?, current: String): Boolean =
    !submitted.isNullOrBlank() && submitted == current
