package com.zeroagent.app

import android.app.UiAutomation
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
        val automation = instrumentation.uiAutomation
        val manager = requireNotNull(instrumentation.targetContext.getSystemService(DisplayManager::class.java))
        val listener = ChromeAssistService.ImageDisplayListener()
        val display = requireNotNull(manager.getDisplay(Display.DEFAULT_DISPLAY))
        val initial = display.rotation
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
            assertTrue(automation.setRotation(rotation))
            val deadline = SystemClock.uptimeMillis() + 10000
            while (display.rotation != rotation && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            instrumentation.waitForIdleSync()
            return frame().also { assertEquals(rotation, it.rotation) }
        }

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
            automation.setRotation(initial)
            automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }
}
