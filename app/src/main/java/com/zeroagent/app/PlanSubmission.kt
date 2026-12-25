package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Owned by the main thread. Invalidate before cancellation, even for non-cooperative replies. */
internal class PlanSubmission {
    private var pending: Job? = null

    fun cancel() {
        val old = pending
        pending = null
        old?.cancel()
    }

    fun start(
        scope: CoroutineScope,
        generate: suspend () -> String,
        failed: () -> Unit,
        accept: (String) -> Unit
    ) {
        if (pending != null) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val text = try {
                    generate()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ensureActive()
                    failed()
                    return@launch
                }
                ensureActive()
                accept(text)
            } finally {
                if (pending === coroutineContext[Job]) pending = null
            }
        }
        pending = job
        job.start()
    }
}

internal fun followupGoal(objective: String, plan: String, draft: String): String {
    val answer = draft.trim()
    val previousPlan = plan.take(6000)
    return objective + "\n\n前回の企画・AIの質問:\n" + previousPlan +
        "\n\nユーザーからの回答・追加指示:\n" + answer +
        "\n\n上記の回答を踏まえて、具体的な次のアクションを含む更新版企画を作成してください。"
}
