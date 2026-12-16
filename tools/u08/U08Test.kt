package com.zeroagent.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class U08Test {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun backupActions() {
        val args = InstrumentationRegistry.getArguments()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
        val launch = requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
        ActivityScenario.launch<MainActivity>(launch).use { scenario ->
            scenario.onActivity {
                val config = it.resources.configuration
                val width = it.window.decorView.resources.displayMetrics.widthPixels / it.resources.displayMetrics.density
                android.util.Log.i("U08", "API=${android.os.Build.VERSION.SDK_INT} width=$width dp font=${config.fontScale}")
                check(android.os.Build.VERSION.SDK_INT == 35)
                check(width == args.getString("width")!!.toFloat())
                check(config.fontScale == args.getString("scale")!!.toFloat())
            }
            val buttons = listOf("外部ファイルに暗号化保存", "外部ファイルから復元").map { label ->
                ui.onNode(hasText(label) and hasClickAction()).assertIsEnabled()
            }
            buttons.forEachIndexed { i, button ->
                button.performScrollTo().assertIsDisplayed()
                val node = button.fetchSemanticsNode()
                val box = node.boundsInRoot
                val label = ui.onNode(hasText(if (i == 0) "外部ファイルに暗号化保存" else "外部ファイルから復元"),
                    useUnmergedTree = true)
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                label.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val text = label.fetchSemanticsNode()
                val rect = text.boundsInRoot
                android.util.Log.i("U08", "button=$i visible=$box size=${node.size} text=$rect lines=${layout.lineCount} overflow=${layout.hasVisualOverflow}")
                check(box.width >= node.size.width - 1 && box.height >= node.size.height - 1)
                check(rect.width >= text.size.width - 1 && rect.height >= text.size.height - 1)
                check(box.intersect(rect) == rect && !layout.hasVisualOverflow)
                check((0 until layout.lineCount).none { layout.isLineEllipsized(it) })
                val other = buttons[1-i].fetchSemanticsNode()
                check(!box.overlaps(other.boundsInRoot))
            }
        }
    }
}
