package com.zeroagent.app

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One owner per process. A continuation launched by analyze belongs to the same run. */
internal object ScreenEntry {
    private val owner = AtomicReference<Any?>()
    val busy get() = owner.get() != null

    internal fun acquire(): Any? = Any().takeIf { owner.compareAndSet(null, it) }
    internal fun release(ticket: Any) = owner.compareAndSet(ticket, null)

    fun tryStart(parent: CoroutineScope, start: (CoroutineScope) -> Unit): Boolean {
        if (!parent.isActive) return false
        val ticket = acquire() ?: return false
        try {
            // Keep button setup synchronous, then wait for all descendants, including cleanup.
            parent.launch(start = CoroutineStart.UNDISPATCHED) {
                coroutineScope { if (isActive) start(this) }
            }.invokeOnCompletion { release(ticket) }
        } catch (error: Throwable) {
            release(ticket)
            throw error
        }
        return true
    }
}
