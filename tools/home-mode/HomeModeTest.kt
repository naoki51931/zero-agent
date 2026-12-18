package com.zeroagent.app

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class HomeModeTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun modeLabelsAndTouchTargets() {
        val args = InstrumentationRegistry.getArguments()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "com.zeroagent.app.hometest")
        check(ctx.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
        val launch = requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
        ActivityScenario.launch<MainActivity>(launch).use { scenario ->
            scenario.onActivity {
                val metrics = it.resources.displayMetrics
                val width = it.window.decorView.width / metrics.density
                val scale = it.resources.configuration.fontScale
                Log.i("U08", "Home width=$width dp font=$scale")
                check(android.os.Build.VERSION.SDK_INT == 35 && metrics.density == 2f)
                check(width == args.getString("width")!!.toFloat())
                check(scale == args.getString("scale")!!.toFloat())
            }
            val buttons = listOf("AI", "人間", "HYBRID").associateWith {
                ui.onNode(hasText(it) and hasClickAction()).assertIsEnabled()
            }
            // Leave room below the last button for Material's expanded touch bounds.
            ui.onNodeWithText("Bitcoin TESTNET").performScrollTo()
            val failures = mutableListOf<String>()
            for ((label, button) in buttons) {
                runCatching {
                    button.performScrollTo().assertIsDisplayed()
                    val node = button.fetchSemanticsNode()
                    val box = node.boundsInRoot
                    val touch = node.touchBoundsInRoot
                    val text = ui.onNode(hasText(label), useUnmergedTree = true)
                    val layouts = mutableListOf<TextLayoutResult>()
                    text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    val layout = layouts.single()
                    val child = text.fetchSemanticsNode()
                    val rect = child.boundsInRoot
                    Log.i("U08", "$label visible=$box touch=$touch size=${node.size} text=$rect lines=${layout.lineCount}")
                    // The emulator is pinned to 2 px/dp. Require the full 48dp touch target.
                    check(touch.width >= 96f && touch.height >= 96f)
                    check(touch.intersect(box) == box)
                    check(box.width >= node.size.width - 1 && box.height >= node.size.height - 1)
                    check(buttons.filterKeys { it != label }.values.none {
                        touch.overlaps(it.fetchSemanticsNode().touchBoundsInRoot)
                    })
                    if (args.getString("width") == "412") {
                        val row = buttons.values.map { it.fetchSemanticsNode().touchBoundsInRoot }
                        check(row.zipWithNext().all { (a, b) -> a.right <= b.left && a.top == b.top })
                    }
                    check(rect.width >= child.size.width - 1 && rect.height >= child.size.height - 1)
                    check(box.intersect(rect) == rect && layout.layoutInput.text.text == label)
                    check(layout.getLineEnd(layout.lineCount - 1, visibleEnd = true) == label.length)
                    check((0 until layout.lineCount).none { layout.isLineEllipsized(it) })
                    for (index in label.indices) {
                        val glyph = layout.getBoundingBox(index)
                        check(glyph.left >= -1 && glyph.right <= rect.width + 1 &&
                            glyph.top >= -1 && glyph.bottom <= rect.height + 1) { "$glyph outside $rect" }
                    }
                }.onFailure { failures.add("$label: " + it.stackTraceToString().take(350)) }
            }
            check(failures.isEmpty()) { failures.joinToString() }
        }
    }
}
