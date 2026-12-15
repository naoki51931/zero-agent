package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtStatusTest {
    @Test fun uncertainOutcomesOnlySuggestInspection() {
        for ((state, expected) in mapOf(
            "generation_submission_unknown" to "生成が受け付けられたか不明",
            "generation_result_unknown" to "今回の生成結果を確認できません",
            "download_intent_unknown" to "ダウンロード操作が受け付けられたか不明",
            "download_result_unknown" to "画像の保存を確認できません",
            "download_requested" to "投稿用コピーの保存結果が不明"
        )) {
            val text = seaArtStatus(state, "", true)
            assertTrue(text.contains(expected))
            assertTrue(text.contains(if (state.startsWith("generation")) "SeaArtの既存" else "端末の保存先"))
            assertTrue(text.contains("4枚すべての保存完了は未確認"))
            assertTrue(text.contains("繰り返さないでください"))
            for (word in listOf("再開", "取り込み", "保存・選択", "クリア", "時間切れ")) assertFalse(text.contains(word))
        }
        assertTrue(seaArtStatus("generation_result_unknown", "結果または保存を確認できず時間切れです。自動再送は行いません", false).contains("時間切れ"))
    }

    @Test fun ordinaryLabelsStayIdentical() {
        for (state in listOf("未開始", "awaiting_generate", "awaiting_download", "download_requested", "x_post_review_pending")) {
            assertEquals("SeaArt操作状態: $state。結果IDとダウンロード後のファイル名・日時が一致する場合だけ取り込みます。照合できない場合は手動で保存・選択してください。",
                seaArtStatus(state, "", false))
        }
    }
}
