package com.zeroagent.app

import java.util.concurrent.CancellationException

/** Verified text is committed before optional screenshot collection; capture failure cannot undo it. */
internal object XSearchPageEvidence {
    data class Page<T, I>(val text: T, val image: I?)

    suspend fun <T, I> collect(
        isCurrent: () -> Boolean,
        collectText: () -> T,
        capture: suspend () -> I?,
        onCaptureError: (Exception) -> Unit = {}
    ): Page<T, I>? {
        if (!isCurrent()) return null
        val text = collectText()
        if (!isCurrent()) return Page(text, null)
        val image = try {
            capture()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onCaptureError(e)
            null
        }
        return Page(text, image)
    }
}
