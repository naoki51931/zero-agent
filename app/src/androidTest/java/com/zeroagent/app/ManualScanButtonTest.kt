package com.zeroagent.app

import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ManualScanButtonTest {
    @Test fun repeatedClicksAndRebindingKeepOneRequestAndItsGuide() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val scope = MainScope()
        val progress = ManualScanProgress()
        val result = CompletableDeferred<String>()
        var calls = 0
        lateinit var started: () -> Unit
        lateinit var button: Button
        lateinit var guide: TextView
        lateinit var detach: () -> Unit
        fun bind() {
            button = Button(instrumentation.targetContext)
            guide = TextView(instrumentation.targetContext)
            detach = button.bindManualScan(scope, progress, { guide.showSeaArtStatus("", it) }) {
                calls++
                started = it
                result.await()
            }
        }
        try {
            instrumentation.runOnMainSync {
                bind()
                button.performClick()
                button.performClick()
                assertFalse(button.isEnabled)
                assertEquals("照合の開始待ち", button.text.toString())
                started()
                detach()
                bind()
                assertEquals("画像を照合中", button.text.toString())
                assertFalse(button.isEnabled)
                button.performClick()
                assertEquals(1, calls)
                result.complete("copy_outcome_unknown")
            }
            instrumentation.runOnMainSync {
                assertTrue(button.isEnabled)
                assertTrue(guide.text.contains("再コピー"))
                assertEquals(1, calls)
                detach()
            }
        } finally {
            scope.cancel()
        }
    }
}
