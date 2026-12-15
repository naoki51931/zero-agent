package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    // A callback may have supplied an image before a timeout or a failed MediaStore update.
    suspend inline fun <T : Any> finish(
        limit: ScreenshotLimit?, image: T?, current: () -> Boolean, enabled: () -> Boolean,
        record: (T) -> Unit, review: (T) -> Unit
    ): ScreenshotLimit? {
        currentCoroutineContext().ensureActive()
        if (limit != null) return limit
        if (image == null) return ScreenshotLimit.FAILED
        if (!current()) return ScreenshotLimit.STALE
        record(image)
        currentCoroutineContext().ensureActive()
        if (!current()) return ScreenshotLimit.STALE
        if (enabled()) {
            if (!current()) return ScreenshotLimit.STALE
            review(image)
        }
        currentCoroutineContext().ensureActive()
        return if (current()) null else ScreenshotLimit.STALE
    }
}
