package com.zeroagent.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class T07Test {
    @get:Rule val ui = createEmptyComposeRule()
    private val draft = "Fictional T07 draft 314"
    private val key = "planFollowupDraft"

    private fun openField(): SemanticsNodeInteraction {
        ui.onNodeWithText("タップして提案とブラウザ操作を開く")
            .performScrollTo().performClick()
        return ui.onNode(hasSetTextAction() and hasText("回答・追加指示"))
            .performScrollTo().assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.expect(value: String) {
        assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText,
            androidx.compose.ui.text.AnnotatedString(value)))
    }

    private fun runPhase(first: Boolean) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "com.zeroagent.app.t07")
        check(android.os.Build.VERSION.SDK_INT == 35)
        check(ctx.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
        val settings = LocalSettings(ctx)
        if (first) {
            check(settings.get(key).isEmpty())
            check(settings.putAllDurably("lastPlan" to "T07 fictional project"))
        } else {
            check(settings.get("t07Fence") == "ready" && settings.get(key) == draft)
        }
        val launch = requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
        check(launch.component?.className == MainActivity::class.java.name)
        ActivityScenario.launch<MainActivity>(launch).use { _ ->
            val field = openField()
            if (first) {
                field.expect("")
                field.performTextReplacement(draft)
                field.expect(draft)
                ui.waitUntil(5000) { settings.get(key) == draft }
                // A synchronous edit on the same preferences drains earlier apply writes.
                // Never write the answer from the test fixture.
                check(settings.putAllDurably("t07Fence" to "ready"))
                check(settings.get(key) == draft)
                report("READY")
                errorAfterTimeout()
            } else {
                field.expect(draft)
                report("RESTORED")
            }
        }
    }

    private fun report(stage: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("stream", "\nT07 $stage ${android.os.Process.myPid()}\n")
        })
    }

    private fun errorAfterTimeout(): Nothing {
        java.util.concurrent.CountDownLatch(1).await(45, java.util.concurrent.TimeUnit.SECONDS)
        error("Host did not stop the live writer")
    }

    @Test fun writeAndHold() = runPhase(true)
    @Test fun coldRead() = runPhase(false)
}
