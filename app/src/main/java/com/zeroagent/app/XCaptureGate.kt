package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Frame
import kotlinx.coroutines.Job

/** Main-thread only, like the service's screenshot callbacks. No frame survives in the gate. */
internal class XCaptureGate {
    private var current: Any? = null
    private val reserved = mutableSetOf<String>()

    fun changed() { current = null }

    fun begin(job: Job, before: Frame?, active: () -> Boolean): Batch {
        val request = Any()
        current = request
        return Batch(request, job, before, active)
    }

    inner class Batch internal constructor(
        private val request: Any,
        private val job: Job,
        private val before: Frame?,
        private val active: () -> Boolean
    ) {
        private var callback = false
        private var output: String? = null
        private var regions: List<Anchor>? = null

        fun live() = current === request && job.isActive && active()

        fun receive(frame: () -> Frame?): Boolean {
            if (callback || !live()) return false
            callback = true
            if (before == null || frame() != before || !live()) {
                if (current === request) changed()
                return false
            }
            return true
        }

        // Reserve even if writing later becomes indeterminate. Never reopen a reused URI.
        fun reserve(uri: String): Boolean {
            if (!live() || !callback || output != null || !uri.startsWith("content://") || !reserved.add(uri)) return false
            output = uri
            return true
        }

        fun published(uri: String, updated: Int, width: Int, height: Int, frame: () -> Frame?): String? {
            if (!live() || output == null || regions != null) return null
            val after = if (uri == output && updated == 1) frame() else null
            if (after == null || after != before || !live()) {
                if (current === request) changed()
                return null
            }
            regions = XImageAssociationGuard.associate(before, after, width, height)
            return output
        }

        /** Consume before invoking storage. Null means hold the result and stop the run. */
        fun record(caller: Job, savedUri: String, frame: () -> Frame?, write: (String, List<Anchor>) -> Int): Int? {
            if (!live() || caller !== job) return null
            val observed = frame()
            if (!live()) return null
            changed()
            val uri = output ?: return null
            val anchors = regions ?: return null
            if (uri != savedUri || observed != before) return null
            if (anchors.isEmpty()) return 0
            return write(uri, anchors).takeIf { it == anchors.size }
        }
    }
}
