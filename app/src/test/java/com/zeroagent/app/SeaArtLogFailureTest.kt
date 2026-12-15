package com.zeroagent.app

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class SeaArtLogFailureTest {
    private val synthetic = "Bearer MOCK_ONLY\r\n/fictional/file?token=FAKE<&>\"\\界"

    @Test fun fixedCategoriesPreserveEarlierEvents() {
        assertEquals("開始\nChrome起動失敗: 権限エラー\\n",
            SeaArtLogFailure.LAUNCH.appendTo("開始\n", SecurityException(synthetic)))
        assertEquals("開始\nSeaArt advance error: 入出力エラー\\n",
            SeaArtLogFailure.ADVANCE.appendTo("開始\n", IOException(synthetic)))
    }

    @Test fun unknownExceptionCannotSupplyLogText() {
        class SyntheticPrivateName : Exception(synthetic, IOException(synthetic)) {
            override val message: String get() = error("message accessed")
            override fun toString(): String = error("toString accessed")
        }
        val failure = SyntheticPrivateName()
        assertEquals("Chrome起動失敗: 操作エラー\\n", SeaArtLogFailure.LAUNCH.appendTo("", failure))
        assertEquals("SeaArt advance error: 操作エラー\\n", SeaArtLogFailure.ADVANCE.appendTo("", failure))
    }

    @Test fun advanceRetainsOnlyExistingTailLimit() {
        val previous = "界".repeat(12000)
        val line = "SeaArt advance error: 操作エラー\\n"
        assertEquals(previous.takeLast(12000 - line.length) + line,
            SeaArtLogFailure.ADVANCE.appendTo(previous, Exception(synthetic)))
    }
}
