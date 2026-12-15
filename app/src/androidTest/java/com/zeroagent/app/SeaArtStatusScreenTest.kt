package com.zeroagent.app

import android.content.Intent
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SeaArtStatusScreenTest {
    @Test fun openFromResearchResultsAndReturnWithChangedState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = LocalSettings(context)
        val key = "seaartPendingState"
        val old = prefs.get(key, "未開始")
        val results = instrumentation.startActivitySync(
            Intent(context, XResearchResultsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            for ((state, expected) in listOf(
                "generation_submission_unknown" to "SeaArtの既存の生成履歴",
                "generation_result_unknown" to "今回の生成結果を確認できません",
                "download_intent_unknown" to "ダウンロード操作が受け付けられたか不明",
                "download_result_unknown" to "端末の保存先",
                "awaiting_generate" to "照合できない場合は手動で保存・選択してください。"
            )) {
                assertTrue(prefs.putAllDurably(key to state))
                val monitor = instrumentation.addMonitor(CharacterDraftActivity::class.java.name, null, false)
                instrumentation.runOnMainSync {
                    (results.window.decorView as ViewGroup).descendants.filterIsInstance<Button>()
                        .single { it.text.toString() == "次の工程：AIキャラ選択 → SeaArt画像生成 → 投稿準備" }
                        .performClick()
                }
                val screen = requireNotNull(instrumentation.waitForMonitorWithTimeout(monitor, 10000))
                try {
                    instrumentation.waitForIdleSync()
                    var label = ""
                    instrumentation.runOnMainSync {
                        label = (screen.window.decorView as ViewGroup).descendants.filterIsInstance<TextView>()
                            .single { it.isShown && it.text.startsWith("SeaArt操作状態: ") }.text.toString()
                    }
                    assertTrue(label, label.contains(state) && label.contains(expected))
                    assertEquals(state.endsWith("_unknown"), label.contains("4枚すべての保存完了は未確認"))
                    assertEquals(state, prefs.get(key))
                } finally {
                    instrumentation.runOnMainSync { screen.finish() }
                    instrumentation.waitForIdleSync()
                }
            }
        } finally {
            instrumentation.runOnMainSync { results.finish() }
            prefs.putAllDurably(key to old)
        }
    }
}
