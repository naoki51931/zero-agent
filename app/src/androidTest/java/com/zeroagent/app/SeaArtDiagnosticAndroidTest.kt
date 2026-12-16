package com.zeroagent.app

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaArtDiagnosticAndroidTest {
    @Test fun reopenedSyntheticDiagnosticsUseOnlyTestKeys() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "diagnostic_${UUID.randomUUID()}_"
        val state = prefix + "seaartPendingState"
        val since = prefix + "seaartPendingSince"
        val error = prefix + "seaartLastError"
        val prefs = LocalSettings(context)
        val login = "SeaArtに手動でログインしてください。認証後に自動再開します"
        val history = "過去に認証待ちを記録しました。現在の認証待ちは確認できません。"
        fun checkDisplay(expected: String, now: Long = 101) {
            val reopened = LocalSettings(context)
            val display = seaArtDiagnostic({ key, fallback -> reopened.get(prefix + key, fallback) }, now)
            assertEquals("直近の操作診断: $expected", display.text)
        }
        try {
            assertTrue(prefs.putAllDurably(state to SeaArtAuthGate.WAITING_STATE, since to "100", error to login))
            checkDisplay(login)
            checkDisplay(history, 900101)
            assertTrue(prefs.putAllDurably(state to ""))
            checkDisplay(history) // cancelled
            assertEquals(login, prefs.get(error))
            assertTrue(prefs.putAllDurably(error to ""))
            checkDisplay("") // failed launch
            val unknown = "生成操作の結果が不明です。自動再送は行いません"
            assertTrue(prefs.putAllDurably(state to "generation_submission_unknown", error to unknown))
            checkDisplay(unknown)
            assertTrue(prefs.putAllDurably(state to "", error to "画面下の創作タブを探索中"))
            checkDisplay("画面下の創作タブを探索中")
        } finally {
            prefs.putAllDurably(state to "", since to "", error to "")
        }
    }
}
