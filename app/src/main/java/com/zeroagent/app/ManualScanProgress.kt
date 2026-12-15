package com.zeroagent.app

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Main-thread only. The importer's lock also serializes display changes. */
internal class ManualScanProgress(private var display: ((Boolean) -> Unit)?) {
    suspend fun <T> scan(lock: Mutex, work: suspend () -> T): T = lock.withLock {
        display?.invoke(true)
        try {
            work()
        } finally {
            display?.invoke(false)
        }
    }

    fun dispose() {
        display?.invoke(false)
        display = null
    }
}
