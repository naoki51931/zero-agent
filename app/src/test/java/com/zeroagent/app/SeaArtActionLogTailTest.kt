package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtActionLogTailTest {
    @Test fun ordinaryBoundariesPreserveOrderAndText() {
        val recent = "ASCII\n日本語🌸\n次の操作✅\n"
        for (size in 11999..12001) {
            val log = "先" + "中".repeat(size - recent.length - 1) + recent
            assertEquals(log.takeLast(12000), log.seaArtActionLogTail())
        }
    }

    @Test fun onlySplitPairIsExcluded() {
        val rest = "日".repeat(11998)
        assertEquals("🌸" + rest, ("A🌸" + rest).seaArtActionLogTail())
        assertEquals(rest + "B", ("🌸" + rest + "B").seaArtActionLogTail())
        assertEquals(rest + "BC", ("🌸" + rest + "BC").seaArtActionLogTail())
    }

    @Test fun newestFailureSurvivesCutAndFollowingAppend() {
        val failure = "SeaArt advance error state=test IllegalStateException: 保存失敗🌸\\n"
        val retained = "前".repeat(11999 - failure.length) + failure
        val result = ("古い行\n🚀" + retained).seaArtActionLogTail()
        assertEquals(retained, result)
        assertEquals(retained.drop(2) + "次へ\n", (result + "次へ\n").seaArtActionLogTail())
    }

    @Test fun unrelatedExistingUnpairedUnitsAreUntouched() {
        val suffix = "\uDC00" + "x".repeat(11999)
        assertEquals(suffix, ("A" + suffix).seaArtActionLogTail())
    }
}
