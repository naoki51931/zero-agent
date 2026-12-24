package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class FollowupButtonState(
    waiting: Boolean,
    answer: String,
    status: String,
    apiKey: String,
    model: String
) {
    val enabled = !waiting && answer.isNotBlank() && status != "PLANNING" &&
        apiKey.isNotBlank() && model.isNotBlank()
    val label = if (waiting) "回答を送信中・AIの応答を待っています…" else "回答を送って企画を更新"
}

// Called on the UI thread. Reserve the button before a second click can arrive.
internal fun CoroutineScope.submitFollowup(
    buttonState: () -> FollowupButtonState,
    setWaiting: (Boolean) -> Unit,
    request: suspend () -> String,
    onSuccess: (String) -> Unit,
    onFailure: (Exception) -> Unit
) {
    if (!isActive || !buttonState().enabled) return
    launch(start = CoroutineStart.UNDISPATCHED) {
        setWaiting(true)
        try {
            val updated = request()
            ensureActive()
            onSuccess(updated)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ensureActive()
            onFailure(failure)
        } finally {
            setWaiting(false)
        }
    }
}
