package com.zeroagent.app

/** A changed fingerprint is a signal only. It proves neither freshness nor goal completion. */
internal object ScreenChangeProbe {
    suspend fun awaitChange(
        before: String?,
        pause: suspend (Long) -> Unit,
        observe: () -> String?
    ): Boolean {
        if (before == null) return false
        repeat(8) {
            pause(450)
            val after = observe()
            if (after != null && after != before) return true
        }
        return false
    }
}
