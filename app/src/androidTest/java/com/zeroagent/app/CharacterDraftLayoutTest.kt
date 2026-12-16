package com.zeroagent.app

import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterDraftLayoutTest {
    @Test fun normalWidthAndText() = verify(360, 1f)
    @Test fun narrowWidthAndLargeText() = verify(320, 2f)

    private fun verify(widthDp: Int, scale: Float) {
        val runner = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(runner.targetContext, CharacterDraftActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = runner.startActivitySync(intent) as CharacterDraftActivity
        runner.waitForIdleSync()
        // Propagate assertion failures to JUnit instead of crashing the main looper.
        var failure: Throwable? = null
        runner.runOnMainSync {
            try {
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                val scroll = content.getChildAt(0) as ScrollView
                val body = scroll.getChildAt(0) as LinearLayout
                // Isolate this real hierarchy from the window's next layout pass.
                content.removeView(scroll)
                val labels = (0 until body.childCount).mapNotNull { body.getChildAt(it) as? TextView }
                val status = labels.single { it.text.startsWith("SeaArt操作状態:") }
                val folder = labels.single { it.text == "SeaArtダウンロード・投稿用コピー保存フォルダを選択" } as Button
                val plan = labels.single { it.text == "AIにキャラを選ばせて生成案を作成（OpenRouter料金あり）" } as Button
                val targets = listOf(status, folder, plan)
                val sizes = targets.map { it.textSize * scale }
                if (scale != 1f) labels.forEach {
                    it.setTextSize(TypedValue.COMPLEX_UNIT_PX, it.textSize * scale)
                }
                val density = activity.resources.displayMetrics.density
                fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec(
                    (dp * density).roundToInt(), View.MeasureSpec.EXACTLY
                )
                // Only the viewport is constrained. Children keep their actual layout params.
                scroll.measure(exact(widthDp), exact(320))
                scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
                scroll.scrollTo(0, 0)
                targets.forEachIndexed { index, view ->
                    val id = "$widthDp dp x$scale target=$index"
                    assertTrue("$id hidden", view.visibility == View.VISIBLE && view.alpha > 0f)
                    assertTrue("$id text shrank", view.textSize >= sizes[index])
                    val layout = requireNotNull(view.layout) { "$id missing layout" }
                    val w = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
                    val h = view.height - view.compoundPaddingTop - view.compoundPaddingBottom
                    val lines = layout.lineCount
                    assertTrue("$id incomplete text", lines > 0 && layout.text.isNotEmpty() &&
                        layout.getLineEnd(lines - 1) == layout.text.length)
                    assertTrue("$id height ${layout.height} > $h", layout.height <= h)
                    val left = body.left + view.left
                    assertTrue("$id outside horizontal viewport", left >= scroll.paddingLeft &&
                        left + view.width <= scroll.width - scroll.paddingRight)
                    for (line in 0 until lines) {
                        val l = layout.getLineLeft(line)
                        val r = layout.getLineRight(line)
                        assertTrue("$id line=$line ellipsized", layout.getEllipsisCount(line) == 0)
                        assertTrue("$id line=$line [$l,$r] width=$w", l >= 0f && r <= w)
                    }
                    // A long status may span multiple viewports. Reach every line in full.
                    val top = body.top + view.top
                    fun reach(y: Int, bottom: Int) {
                        scroll.scrollTo(0, y - scroll.paddingTop)
                        val start = scroll.scrollY + scroll.paddingTop
                        val end = scroll.scrollY + scroll.height - scroll.paddingBottom
                        assertTrue("$id [$y,$bottom] outside [$start,$end]", y >= start && bottom <= end)
                    }
                    if (view is Button) {
                        reach(top, top + view.height)
                    } else {
                        val origin = top + view.totalPaddingTop
                        for (line in 0 until lines) {
                            reach(origin + layout.getLineTop(line), origin + layout.getLineBottom(line))
                        }
                    }
                    android.util.Log.i("A09", "$id lines=$lines area=${w}x$h scrollY=${scroll.scrollY}")
                }
                assertTrue("Expected actual vertical scrolling", scroll.scrollY > 0)
            } catch (error: Throwable) {
                failure = error
            } finally {
                activity.finish()
            }
        }
        failure?.let { throw it }
    }
}
