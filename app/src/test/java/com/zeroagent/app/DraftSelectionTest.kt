package com.zeroagent.app

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DraftSelectionTest {
    private val queue = ArrayDeque<Runnable>()
    private val dispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
    }
    private fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    private val gate = DraftSelection()
    private val scope = CoroutineScope(dispatcher)
    private val result = CompletableDeferred<Unit>()
    private var starts = 0
    private var confirm: (() -> Unit)? = null
    private fun render(owner: CoroutineScope = scope) = gate.callback(owner, { true }, { confirm = it }) {
        starts++
        result.await()
    }

    @Test fun burst() {
        val button = render()
        val counts = mutableListOf<Int>()
        fun tap(click: () -> Unit) {
            repeat(10) { click() }
            drain()
            counts.add(starts)
        }
        tap(button)
        tap(button)
        result.complete(Unit)
        drain()
        tap(button)
        tap(render())
        assertEquals(listOf(1, 1, 1, 1), counts)
        repeat(10) { checkNotNull(confirm).invoke() }
        drain()
        assertEquals(2, starts)
    }

    @Test fun recreationAndCancellation() {
        val old = render()
        old()
        drain()
        val replacement = render(CoroutineScope(dispatcher))
        replacement()
        scope.cancel()
        drain()
        old()
        replacement()
        assertEquals(1, starts)
        checkNotNull(confirm).invoke()
        result.complete(Unit)
        drain()
        assertEquals(2, starts)
    }

    @Test fun cancelledBeforeDispatchAndUnknownFailure() {
        render()()
        scope.cancel()
        drain()
        assertEquals(0, starts)
        var failures = 0
        val owner = CoroutineScope(dispatcher + SupervisorJob() + CoroutineExceptionHandler { _, _ -> failures++ })
        val button = gate.callback(owner, { true }, { confirm = it }) {
            starts++
            error("unknown result")
        }
        button()
        val approved = checkNotNull(confirm)
        approved()
        drain()
        approved()
        repeat(10) { button() }
        drain()
        assertEquals(1, failures)
        assertEquals(1, starts)
        checkNotNull(confirm).invoke()
        drain()
        assertEquals(2, starts)
    }
}
