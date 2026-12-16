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

class A07Test {
    @get:Rule val ui = createEmptyComposeRule()
    private val draft = "Fictional A07 draft 314"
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
        check(ctx.packageName == "com.zeroagent.app.a07")
        check(android.os.Build.VERSION.SDK_INT == 35)
        check(ctx.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
        val settings = LocalSettings(ctx)
        if (first) {
            check(settings.get(key).isEmpty())
            check(settings.putAllDurably("lastPlan" to "A07 fictional project"))
        } else {
            check(settings.get(key) == draft)
        }
        val launch = requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
        check(launch.component?.className == MainActivity::class.java.name)
        ActivityScenario.launch<MainActivity>(launch).use { scenario ->
            val field = openField()
            if (first) {
                field.expect("")
                field.performTextReplacement(draft)
                field.expect(draft)
                ui.waitUntil(5000) { settings.get(key) == draft }
                scenario.recreate()
                openField().expect(draft)
            } else {
                field.expect(draft)
            }
        }
    }

    @Test fun inputAndRecreate() = runPhase(true)
    @Test fun coldRead() = runPhase(false)
}
