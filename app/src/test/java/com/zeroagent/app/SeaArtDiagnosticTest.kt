package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtDiagnosticTest {
    private val login = "SeaArtに手動でログインしてください。認証後に自動再開します"
    private val history = SeaArtDiagnostic("直近の操作診断: 過去に認証待ちを記録しました。現在の認証待ちは確認できません。")
    private fun display(state: String, error: String = login, since: String = "100", now: Long = 101L) =
        seaArtDiagnostic({ key, fallback ->
            when (key) {
                "seaartPendingState" -> state
                "seaartLastError" -> error
                "seaartPendingSince" -> since
                else -> fallback
            }
        }, now)

    @Test fun waitingThroughDeadline() {
        assertEquals(SeaArtDiagnostic("直近の操作診断: $login", 1L),
            display(SeaArtAuthGate.WAITING_STATE, now = 900100))
    }

    @Test fun cancelledWithSavedNotice() = assertEquals(history, display(""))

    @Test fun expiredBeforeAndAfterCleanup() {
        assertEquals(history, display(SeaArtAuthGate.WAITING_STATE, now = 900101))
        assertEquals(history, display("", now = 900101))
    }

    @Test fun startFailureLeavesClearedErrorAlone() {
        assertEquals(SeaArtDiagnostic("直近の操作診断: "), display("", ""))
    }

    @Test fun missingEvidence() {
        for (since in listOf("", "0", "bad", "102")) {
            assertEquals(history, display(SeaArtAuthGate.WAITING_STATE, since = since))
        }
        assertEquals(history, display("awaiting_create"))
    }

    @Test fun unknownResultAndOrdinaryDiagnosticsSurvive() {
        for ((state, error) in listOf(
            "generation_submission_unknown" to "生成操作の結果が不明です。自動再送は行いません",
            "download_submission_unknown" to "ダウンロード操作の結果が不明です。自動再試行は行いません",
            "" to "画像創作画面で指定モデルを確認できません",
            "" to "記録: $login"
        )) assertEquals(SeaArtDiagnostic("直近の操作診断: $error"), display(state, error))
    }
}
