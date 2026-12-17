package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinuousStopMessageTest {
    private val steps = "最大50回の操作を終了しました。目標達成は未確認です"
    private val unknown = "連続操作を停止しました。停止理由と目標達成は未確認です"

    @Test fun exhaustedWithStepsLeft() {
        assertEquals("復旧回数の上限に達したため停止しました。目標達成は未確認です",
            continuousStopMessage(true, true, false, 12, 3, 3))
    }

    @Test fun finalStepDoesNotImplyRecoveryExhaustion() {
        for (attempts in 0..3) {
            assertEquals(steps, continuousStopMessage(true, true, false, 0, attempts, 3))
            assertEquals(steps, continuousStopMessage(true, true, true, 0, attempts, 3))
        }
    }

    @Test fun insufficientOrInconsistentEvidence() {
        assertEquals(unknown, continuousStopMessage(true, true, false, 12, 2, 3))
        assertEquals(unknown, continuousStopMessage(true, true, true, 12, 3, 3))
        assertEquals(unknown, continuousStopMessage(true, true, false, -1, 3, 3))
        assertEquals(unknown, continuousStopMessage(true, true, false, 12, 4, 3))
    }

    @Test fun failureKeepsPriority() {
        for (remaining in listOf(0, 12)) {
            assertEquals("操作に失敗したため停止しました",
                continuousStopMessage(true, false, false, remaining, 3, 3))
        }
    }

    @Test fun lateResultDoesNotReplaceStopOrNewRun() {
        assertNull(continuousStopMessage(false, true, false, 0, 3, 3))
        assertNull(continuousStopMessage(false, false, false, 12, 0, 3))
    }
}
