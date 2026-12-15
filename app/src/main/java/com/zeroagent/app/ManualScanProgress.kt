package com.zeroagent.app

import kotlinx.coroutines.CancellationException

// Main thread only. A recreated screen observes the same request until IO unwinds.
internal class ManualScanProgress {
    enum class Phase { IDLE, WAITING, SCANNING }
    private val observers = mutableSetOf<(Phase, String?) -> Unit>()
    private var phase = Phase.IDLE

    fun observe(observer: (Phase, String?) -> Unit): () -> Unit {
        observers.add(observer)
        observer(phase, null)
        return { observers.remove(observer) }
    }

    private fun publish(next: Phase, status: String? = null) {
        phase = next
        observers.toList().forEach { it(next, status) }
    }

    suspend fun run(scan: suspend (() -> Unit) -> String) {
        if (phase != Phase.IDLE) return
        var status: String? = null
        try {
            publish(Phase.WAITING)
            status = scan { publish(Phase.SCANNING) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status = "error"
        } finally {
            publish(Phase.IDLE, status)
        }
    }
}
