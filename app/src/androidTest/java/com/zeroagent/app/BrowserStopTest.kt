package com.zeroagent.app

import android.widget.Button
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

/** In-process main queue and stop button with no browser, credentials or network. */
class BrowserStopTest {
    @Test fun lateGoalCannotAffectReplacementOrTriggerAnotherSend() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val owner = BrowserRequest()
            val stop = Button(instrumentation.targetContext).apply {
                setOnClickListener { owner.stop() }
            }
            lateinit var late: Continuation<OpenRouterActionGateway.Reply>
            var sends = 0
            var cancellations = 0
            var effects = 0
            val gateway = OpenRouterActionGateway { _, _ ->
                sends++
                if (sends == 1) suspendCoroutine { late = it }
                else suspendCancellableCoroutine { pending ->
                    pending.invokeOnCancellation { cancellations++ }
                }
            }
            try {
                owner.launch(scope) {
                    val done = OpenRouterGoalVerifier(gateway).verify("fake", "fake/model", "goal", "page")
                    if (!done) gateway.complete("fake", "fake/model", JSONArray().put("page"))
                    effects++
                }
                stop.performClick()
                owner.launch(scope) {
                    gateway.complete("fake", "fake/model", JSONArray().put("page"))
                    effects++
                }
                late.resume(OpenRouterActionGateway.Reply(200,
                    """{"choices":[{"message":{"content":"{\"completed\":false}"}}]}"""))
                assertTrue(owner.running)
                assertEquals(0, cancellations)
                stop.performClick()
                assertFalse(owner.running)
                assertEquals(1, cancellations)
                assertEquals(2, sends)
                assertEquals(0, effects)
            } finally {
                scope.cancel()
            }
        }
    }
}
