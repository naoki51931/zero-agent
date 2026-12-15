package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecoveryLimitTest {
    private val limit = "復旧回数の上限に達したため停止しました。目標達成は未確認です"
    private val success = "現在の画面から目標達成を確認しました。連続操作を終了します"
    private val events = mutableListOf<String>()

    // Replace analyze and both model calls with trace entries. Start after the
    // initial action, then feed each actual continuation back into the same gate.
    private fun result(
        used: Int = 0,
        verifiedOnThird: Boolean = false,
        changed: Boolean = false,
        active: Boolean = true,
        remaining: Int = 49,
        ok: Boolean = true
    ) {
        finishAutomaticStep(used, remaining, ok, changed, active,
            record = { events.add("record $used") },
            stop = { count, status -> events.add("stop $count $status") },
            continueRun = { next, status ->
                events.add("analyze $next")
                if (next > 0) {
                    assertEquals("操作結果を再確認します（復旧 $next / 3）", status)
                    events.add("verify $next")
                    if (shouldSuggestAfterVerification(verifiedOnThird && next == 3, true,
                            { events.add(it) })) {
                        events.add("suggest $next")
                        events.add("execute $next")
                        result(next, verifiedOnThird, remaining = remaining - 1)
                    }
                } else {
                    events.add(status)
                }
            })
    }

    private val throughThirdCheck = listOf(
        "record 0",
        "analyze 1", "verify 1", "suggest 1", "execute 1", "record 1",
        "analyze 2", "verify 2", "suggest 2", "execute 2", "record 2",
        "analyze 3", "verify 3"
    )

    @Test fun threeRecoveriesThenNoMoreCalls() {
        result()
        assertEquals(throughThirdCheck + listOf(
            "suggest 3", "execute 3", "record 3", "stop 3 $limit"
        ), events)
    }

    @Test fun verifiedOnThirdStopsBeforeSuggestion() {
        result(verifiedOnThird = true)
        assertEquals(throughThirdCheck + success, events)
    }

    @Test fun changeResetsConsecutiveCountWithoutClaimingSuccess() {
        result(3, changed = true)
        assertEquals(listOf("record 3", "analyze 0", "画面の変化を確認。次の操作を解析します"), events)
    }

    @Test fun failedThirdAndOverBudgetCannotRetry() {
        result(3, ok = false)
        result(4, changed = true)
        assertEquals(listOf("record 3", "stop 3 $limit", "stop 3 $limit"), events)
    }

    @Test fun stoppedOrSupersededTokenRejectsLateResults() {
        assertEquals(true, acceptAutomaticResult(true, 7, 7))
        assertFalse(acceptAutomaticResult(false, 7, 7))
        assertFalse(acceptAutomaticResult(false, 7, 8))
        assertFalse(acceptAutomaticResult(true, 7, 8))
    }

    @Test fun lateVerificationAndObservationCannotPublishOrLearn() {
        for (verified in listOf(true, false)) {
            assertFalse(shouldSuggestAfterVerification(verified, false) { events.add(it) })
        }
        result(2, active = false)
        result(3, active = false, remaining = 0)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun lastAvailableStepAllowsThirdButNoFurtherAnalysis() {
        result(2, remaining = 1)
        assertEquals(listOf("record 2", "analyze 3", "verify 3", "suggest 3", "execute 3",
            "record 3", "stop 3 最大50回の操作を終了しました。目標達成は未確認です"), events)
    }

    @Test fun noRemainingStepsEvenWithProgressOrFailure() {
        result(2, remaining = 0, changed = true)
        result(2, remaining = 0, ok = false)
        assertEquals(listOf("record 2", "stop 2 最大50回の操作を終了しました。目標達成は未確認です",
            "record 2", "stop 2 操作に失敗したため停止しました"), events)
    }
}
