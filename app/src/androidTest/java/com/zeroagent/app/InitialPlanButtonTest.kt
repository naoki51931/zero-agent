package com.zeroagent.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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
}
