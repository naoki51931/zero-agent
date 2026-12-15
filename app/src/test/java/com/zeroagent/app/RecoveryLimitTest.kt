package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryLimitTest {
    private val stops = mutableListOf<String>()
    private val analyses = mutableListOf<Pair<Int, String>>()
    private val limit = "画面変化なし。復旧回数の上限に達したため停止しました。目標達成は未確認です"

    // Fake the single continuation into analyze, upstream of AI and execution.
    private fun step(used: Int, ok: Boolean = true, changed: Boolean = false,
                     active: Boolean = true, remaining: Int = 40) {
        finishAutomaticStep(used, remaining, ok, changed, active,
            stop = { stops.add(it) },
            continueRun = { count, status -> analyses.add(count to status) })
    }

    @Test fun beforeLimit() {
        step(1)
        assertEquals(listOf(2 to "操作結果を再確認します（復旧 2 / 3）"), analyses)
        assertEquals(0, stops.size)
    }

    @Test fun finalSlotStopsWithoutAnotherAnalysis() {
        step(2)
        assertEquals(0, analyses.size)
        assertEquals(listOf(limit), stops)
    }

    @Test fun exhaustedCannotRestartOrMaskLimitWithFailure() {
        step(3, ok = false)
        step(3, changed = true)
        step(4)
        assertEquals(0, analyses.size)
        assertEquals(List(3) { limit }, stops)
    }

    @Test fun cancellationPreservesExistingStopNotice() {
        step(2, active = false)
        step(3, active = false)
        assertEquals(0, analyses.size)
        assertEquals(0, stops.size)
    }

    @Test fun stepCapIsDistinct() {
        step(0, remaining = 0)
        assertEquals(0, analyses.size)
        assertEquals(listOf("最大50回の操作を終了しました。目標達成は未確認です"), stops)
    }

    @Test fun changeBeforeLimitClearsConsecutiveCount() {
        step(2, changed = true)
        assertEquals(listOf(0 to "画面の変化を確認。次の操作を解析します"), analyses)
        assertEquals(0, stops.size)
    }
}
