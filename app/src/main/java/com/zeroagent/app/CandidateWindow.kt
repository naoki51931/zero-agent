package com.zeroagent.app

internal data class CandidateWindow(val pkg: String, val id: Int, val page: String)

// Confined to the service main thread, including proposal continuations.
internal class CandidateTicket(private val source: CandidateWindow?, private val observedAt: Long) {
    private var valid = true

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
        if (foreground() != origin || elapsedRealtime() - observedAt !in 0L..30_000L) return false
        return action()
    }
}
