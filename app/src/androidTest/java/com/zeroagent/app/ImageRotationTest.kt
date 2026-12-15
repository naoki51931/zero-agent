package com.zeroagent.app

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import android.graphics.Bitmap
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import com.zeroagent.app.XImageAssociationGuard.Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageRotationTest {
    @Test fun stablePortraitLandscapeAndReturn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val manager = requireNotNull(instrumentation.targetContext.getSystemService(DisplayManager::class.java))
        val listener = ChromeAssistService.ImageDisplayListener()
        val display = requireNotNull(manager.getDisplay(Display.DEFAULT_DISPLAY))
        fun withActivity(block: (MainActivity) -> Unit) {
            instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
                block(activity)
            }
        }
        val viewport = Box(0, 0, 200, 200)
        val anchors = listOf(Anchor("123456", "a".repeat(64), viewport, Box(20, 30, 100, 140)))

        fun frame(): Frame {
            val size = Point()
            @Suppress("DEPRECATION")
            display.getRealSize(size)
            var generation = -1L
            instrumentation.runOnMainSync { generation = listener.generation }
            return Frame(1, display.rotation, viewport, anchors, size.x, size.y, generation)
        }

        fun rotate(rotation: Int): Frame {
            withActivity {
                it.requestedOrientation = if (rotation == 0) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            val deadline = SystemClock.uptimeMillis() + 10000
            while (display.rotation != rotation && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            instrumentation.waitForIdleSync()
            while (SystemClock.uptimeMillis() < deadline) {
                var ready = false
                instrumentation.runOnMainSync {
                    ready = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).any { it is MainActivity && it.hasWindowFocus() }
                }
                if (ready) break
                SystemClock.sleep(50)
            }
            return frame().also { assertEquals(rotation, it.rotation) }
        }

        instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        instrumentation.waitForIdleSync()
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        try {
            val portrait = rotate(0)
            assertTrue(portrait.displayWidth < portrait.displayHeight)
            val bitmap = Bitmap.createBitmap(portrait.displayWidth, portrait.displayHeight, Bitmap.Config.ARGB_8888)
            try {
                fun match(a: Frame, b: Frame) =
                    XImageAssociationGuard.associate(a, b, bitmap.width, bitmap.height)
                assertEquals(anchors, match(portrait, frame()))
                val landscape = rotate(1)
                assertTrue(landscape.displayWidth > landscape.displayHeight)
                assertEquals(emptyList<Anchor>(), match(portrait, landscape))
                val returned = rotate(0)
                assertTrue(returned.generation > portrait.generation)
                assertEquals(emptyList<Anchor>(), match(portrait, returned))
                assertEquals(anchors, match(returned, frame()))
            } finally { bitmap.recycle() }
        } finally {
            manager.unregisterDisplayListener(listener)
            withActivity { it.finish() }
        }
    }
}
