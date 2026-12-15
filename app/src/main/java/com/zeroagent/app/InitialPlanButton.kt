package com.zeroagent.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.*

// Confined to the UI thread. A cancelled blocking read may unwind after a new click.
internal class InitialPlanState {
    private var active by mutableStateOf<Job?>(null)
    val waiting get() = active != null

    suspend fun runRequest(request: suspend () -> Unit) {
        if (waiting) return
        val job = currentCoroutineContext().job
        job.ensureActive()
        active = job
        try {
            request()
        } finally {
            if (active === job) active = null
        }
    }

    fun leave() {
        val job = active
        active = null
        job?.cancel()
    }
}

@Composable
internal fun InitialPlanButton(state: InitialPlanState, enabled: Boolean, request: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(state) {
        onStopOrDispose { state.leave() }
    }
    Button(
        modifier = Modifier.fillMaxWidth().height(64.dp),
        enabled = enabled && !state.waiting,
        onClick = { scope.launch(start = CoroutineStart.UNDISPATCHED) { state.runRequest(request) } }
    ) { Text(if (state.waiting) "AIの応答を待っています" else "企画生成・拡散案を作る") }
    if (state.waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
}
