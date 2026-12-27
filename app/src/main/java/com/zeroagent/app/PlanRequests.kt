package com.zeroagent.app

import kotlinx.coroutines.*

/** Immutable click inputs. Do not generate a toString containing credentials or prompts. */
internal class PlanInput(
    val key: String, val model: String, val goal: String, val effort: String,
    val provider: String, val mode: String, val previous: String, val title: String,
    val answer: String, val update: Boolean
) {
    fun matches(other: PlanInput) =
        key == other.key && model == other.model && goal == other.goal && effort == other.effort &&
            mode == other.mode && provider == other.provider && previous == other.previous &&
            title == other.title && answer == other.answer && update == other.update

    fun prompt(): String = if (!update) goal else
        goal + "\n\n前回の企画・AIの質問:\n" + previous.take(6000) +
            "\n\nユーザーからの回答・追加指示:\n" + answer.trim() +
            "\n\n上記の回答を踏まえて、具体的な次のアクションを含む更新版企画を作成してください。"
}

/** Confined to the UI thread. Reserve ownership before dispatch, even for queued taps. */
internal class PlanRequests(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::nanoTime
) {
    private var owner: Job? = null
    private var lastStart: Long? = null

    fun cancel(): Boolean {
        val job = owner ?: return false
        owner = null
        job.cancel()
        return true
    }

    fun start(
        input: PlanInput,
        current: () -> Boolean,
        create: suspend (String, String, String, String) -> String,
        waiting: () -> Unit,
        stopped: () -> Unit,
        accept: (String) -> Unit
    ) {
        val started = now()
        if (!scope.isActive || owner != null || lastStart?.let { started - it < 600_000_000L } == true) return
        if (input.key.isBlank() || input.model.isBlank() ||
            (input.update && (input.previous.isBlank() || input.answer.isBlank())) || !current()) return

        val purpose = if (input.update) UsagePurpose.UPDATE else UsagePurpose.PLAN
        val job = scope.launch(PlanUsage(purpose), start = CoroutineStart.LAZY) {
            fun valid() = isActive && owner === coroutineContext.job && current() &&
                now() - started < 20_000_000_000L
            var accepted = false
            try {
                if (!valid()) return@launch
                val text = create(input.key, input.model, input.prompt(), input.effort)
                if (!valid() || text.isBlank()) return@launch
                accept(text)
                accepted = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never put provider errors in the plan, draft, status or log.
            } finally {
                if (owner === coroutineContext.job) {
                    owner = null
                    if (!accepted) stopped()
                }
            }
        }
        owner = job
        lastStart = started
        waiting()
        job.start()
    }
}
