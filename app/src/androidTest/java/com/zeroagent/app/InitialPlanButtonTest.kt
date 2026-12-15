package com.zeroagent.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.zeroagent.app.openrouter.OpenRouterClient
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class InitialPlanButtonTest {
    @get:Rule val ui = createComposeRule()

    @Test fun onlyClickStartsRequest() {
        val visible = mutableStateOf(true)
        val enabled = mutableStateOf(true)
        var reply = CompletableDeferred<Unit>()
        var calls = 0
        var completions = 0
        ui.setContent {
            if (visible.value) Column {
                InitialPlanButton(remember { InitialPlanState() }, enabled.value) {
                    calls++
                    reply.await()
                    completions++
                }
            }
        }
        val button = ui.onNodeWithText("企画生成・拡散案を作る")
        val waiting = ui.onNodeWithText("AIの応答を待っています")
        waiting.assertDoesNotExist()
        ui.runOnIdle { assertEquals(0, calls) }
        button.performClick()
        waiting.assertIsDisplayed().assertIsNotEnabled()
        ui.runOnIdle { enabled.value = false }
        waiting.assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(1, calls)
            reply.complete(Unit)
        }
        waiting.assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(1, completions)
            enabled.value = true
            reply = CompletableDeferred()
        }
        button.performClick()
        waiting.assertIsDisplayed()
        ui.runOnIdle { visible.value = false }
        waiting.assertDoesNotExist()
        ui.runOnIdle {
            reply.complete(Unit)
            visible.value = true
        }
        button.assertIsEnabled()
        waiting.assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(2, calls)
            assertEquals(1, completions)
        }
    }

    @Test fun leavingButtonCancelsHttpAndReturnDoesNotSend() {
        val visible = mutableStateOf(true)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val published = AtomicInteger()
        lateinit var call: Call
        val client = OpenRouterClient(OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            call = chain.call()
            started.countDown()
            release.await(15, TimeUnit.SECONDS)
            throw IOException("synthetic disconnect")
        }.build())
        ui.setContent {
            if (visible.value) Column {
                InitialPlanButton(remember { InitialPlanState() }, true) {
                    client.requestInitialPlan("fake", "fake/model", "test", "high") {
                        published.incrementAndGet()
                    }
                }
            }
        }
        val button = ui.onNodeWithText("企画生成・拡散案を作る")
        try {
            button.performClick()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            ui.onNodeWithText("AIの応答を待っています").assertIsDisplayed()
            ui.runOnIdle { visible.value = false }
            button.assertDoesNotExist()
            ui.waitForIdle()
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
        }
        ui.runOnIdle { visible.value = true }
        button.assertIsEnabled()
        ui.onNodeWithText("AIの応答を待っています").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(1, calls.get())
            assertEquals(0, published.get())
        }
    }
}
