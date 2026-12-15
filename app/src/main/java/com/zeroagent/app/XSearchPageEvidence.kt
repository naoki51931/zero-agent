package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal object XSearchPageEvidence {
    // A non-null limit ends the whole user request, including remaining queries.
    suspend fun collect(
        sdk: Int,
        current: () -> Boolean,
        saveVerified: () -> Unit,
        capture: suspend () -> ScreenshotLimit?,
        timeoutMs: Long = 12_000
    ): ScreenshotLimit? {
        if (!current()) return ScreenshotLimit.STALE
        saveVerified()
        if (!current()) return ScreenshotLimit.STALE
        ScreenshotLimit.forSdk(sdk)?.let { return it }
        return try {
            // Wrap success so timeout cannot be confused with a null limit.
            val result = withTimeoutOrNull(timeoutMs) { Result.success(capture()) }
                ?: return ScreenshotLimit.TIMEOUT
            result.getOrThrow() ?: if (current()) null else ScreenshotLimit.STALE
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            ScreenshotLimit.DENIED
        } catch (_: Exception) {
            ScreenshotLimit.FAILED
        }
    }
}
