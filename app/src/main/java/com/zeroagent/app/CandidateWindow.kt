package com.zeroagent.app

internal data class CandidateWindow(val pkg: String, val id: Int, val page: String)

// Confined to the service main thread, including proposal continuations.
internal class CandidateTicket(private val source: CandidateWindow?, private val observedAt: Long) {
    private var valid = true

    private fun withinLifetime(now: Long) = now - observedAt in 0L..30_000L
    fun isFresh(now: Long) = valid && source != null && withinLifetime(now)

    fun onEvent(windowChanged: Boolean) {
        if (windowChanged) valid = false
    }

    fun execute(
        nodePackage: String?, nodeWindow: Int?,
        foreground: () -> CandidateWindow?, elapsedRealtime: () -> Long,
        action: () -> Boolean
    ): Boolean {
        if (!valid) return false
        valid = false
        val origin = source ?: return false
        if (origin.pkg.isBlank() || origin.id < 0 || origin.page.isBlank() ||
            nodePackage != origin.pkg || nodeWindow != origin.id) return false
        if (foreground() != origin || !withinLifetime(elapsedRealtime())) return false
        return action()
    }
}

// The same numeric index can refer to a different node after a new observation.
internal class CandidateProposal<T>(
    private val ticket: CandidateTicket, val index: Int, private val automatic: Boolean, val action: T
) {
    fun matches(current: CandidateTicket?, automaticRun: Boolean) =
        ticket === current && automatic == automaticRun
}
