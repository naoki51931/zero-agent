package com.zeroagent.app

import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class CharacterDraftLifecycleTest {
    @Test fun lateRenderLeavesDiagnosticAloneUntilResume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val settings = LocalSettings(instrumentation.targetContext)
        // Do not resume a real import or overwrite any app settings.
        assumeTrue(settings.get("seaartPendingState").isEmpty())
        val expected = "直近の操作診断: " + settings.get("seaartLastError", "なし")
        assumeTrue(settings.get("seaartLastError").isEmpty())
        ActivityScenario.launch(CharacterDraftActivity::class.java).use { scenario ->
            lateinit var screen: CharacterDraftActivity
            lateinit var label: TextView
            scenario.onActivity { activity ->
                screen = activity
                val matches = arrayListOf<View>()
                activity.window.decorView.findViewsWithText(matches, "直近の操作診断:", View.FIND_VIEWS_WITH_TEXT)
                label = matches.single() as TextView
                assertEquals(expected, label.text.toString())
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            instrumentation.runOnMainSync {
                label.text = "停止中"
                // Simulate completion of the existing asynchronous work without doing I/O.
                screen.javaClass.getDeclaredMethod("render").apply { isAccessible = true }.invoke(screen)
                assertEquals("停止中", label.text.toString())
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { assertEquals(expected, label.text.toString()) }
        }
    }
}
