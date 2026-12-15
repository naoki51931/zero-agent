package com.zeroagent.app

import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SeaArtManualHandoffViewTest {
    @Test fun manualGuideReplacesSavePromptAndClearsOnSuccess() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = TextView(instrumentation.targetContext)
            for (status in listOf("copy_failed", "copy_outcome_unknown", "ambiguous")) {
                view.showSeaArtStatus("download_requested", status)
                assertTrue(view.text.contains("保存先"))
                assertEquals(status == "copy_outcome_unknown", view.text.contains("4枚"))
                assertFalse(view.text.contains("保存・選択"))
                for (success in listOf("image_saved", "imported")) {
                    view.showSeaArtStatus("awaiting_download", success)
                    assertFalse(view.text.contains("保存先"))
                    assertFalse(view.text.contains("再コピー"))
                    assertEquals(success == "image_saved", view.text.contains("未完了"))
                }
            }
        }
    }
}
