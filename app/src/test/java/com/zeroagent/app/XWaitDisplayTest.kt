package com.zeroagent.app

import com.zeroagent.app.XResultRecovery.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XWaitDisplayTest {
    @Test fun finalDisplayKeepsEachVerifiedStopInsteadOfGenericSummary() {
        for ((event, expected) in mapOf(
            Outcome.BLOCKED to "認証・入力画面を検出したため停止しました",
            Outcome.WRONG_WINDOW to "X以外の画面に切り替わったため停止しました",
            Outcome.TIMED_OUT to "指定した語の検索結果を確認できず時間切れになりました"
        )) {
            val display = XWaitDisplay(1)
            assertEquals(expected, display.recordStop(event))
            assertEquals(expected, display.finalText(true, 1) { error("Unexpected summary") })
        }
    }

    @Test fun manualStopAndReplacedTaskSkipFinalWrite() {
        val old = XWaitDisplay(1)
        old.recordStop(Outcome.TIMED_OUT)
        assertNull(old.finalText(false, 1) { error("Stopped") })
        assertNull(old.finalText(true, 2) { error("Replaced") })
        assertEquals("通常の集計", XWaitDisplay(2).finalText(true, 2) { "通常の集計" })
    }

    @Test fun onlyVerifiedStopsCanReplaceExistingText() {
        for (event in listOf(Outcome.RESULTS, Outcome.EMPTY, Outcome.CANCELLED)) {
            val display = XWaitDisplay(3)
            check(runCatching { display.recordStop(event) }.isFailure)
            if (event == Outcome.CANCELLED) {
                assertNull(display.finalText(false, 3) { error("Cancelled") })
            } else {
                val original = if (event == Outcome.EMPTY) "指定した語の検索結果は0件でした" else "通常の集計"
                assertEquals(original, display.finalText(true, 3) { original })
            }
        }
    }
}
