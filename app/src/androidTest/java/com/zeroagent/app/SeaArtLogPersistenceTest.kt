package com.zeroagent.app

import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SeaArtLogPersistenceTest {
    @Test fun reopenDisplayCopyAndClearSyntheticLog() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "mock_log_" + UUID.randomUUID()
        // AndroidX and its keyset manager may resolve the application context.
        val isolated = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int) =
                base.getSharedPreferences(file, mode)
        }
        fun open() = seaArtLog { LocalSettings(isolated) }
        try {
            val normal = "正常 MockException\n"
            assertTrue(open().replace(normal))
            open().append(SeaArtLogFailure.LAUNCH.line(SecurityException("MOCK")))
            open().append(SeaArtLogFailure.ADVANCE.line(Exception("MOCK")))
            val shown = requireNotNull(open().display())
            assertEquals(normal + "Chrome起動失敗: 権限エラー\\nSeaArt advance error: 操作エラー\\n", shown)
            val clip = ClipData.newPlainText("SeaArt操作ログ", shown)
            assertEquals(shown, clip.getItemAt(0).text.toString())
            assertTrue(LocalSettings(isolated).get("seaartActionLogSince").isNotEmpty())
            assertTrue(open().replace(""))
            assertEquals("", LocalSettings(isolated).get("seaartActionLog"))
            assertEquals("", LocalSettings(isolated).get("seaartActionLogSince"))
        } finally {
            base.deleteSharedPreferences(file)
        }
    }
}
