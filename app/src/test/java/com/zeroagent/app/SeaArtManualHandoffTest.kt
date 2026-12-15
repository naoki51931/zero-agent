package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtManualHandoffTest {
    @Test fun noWriteIsDistinctFromUncertainWrite() {
        for (status in listOf("permission_needed", "copy_failed", "ambiguous", "missing_timestamp")) {
            val text = manualImportHandoff(status)
            assertTrue(status, text.contains("コピー未実行"))
            assertFalse(text.contains("4枚"))
        }
        val permission = manualImportHandoff("permission_needed")
        assertTrue(permission.contains("同じ保存先を再選択"))
        assertTrue(permission.contains("別のフォルダは使用できません"))
    }

    @Test fun uncertainOrUnrecognizedResultsRequireInspectionOnly() {
        for (status in listOf(SeaArtCopyGuard.STARTED, SeaArtCopyGuard.INTERRUPTED, "error", "unavailable", "private")) {
            val text = manualImportHandoff(status)
            assertTrue(status, text.contains("再生成・再ダウンロード・再コピーはせず"))
            assertTrue(text.contains("保存先に今回の別々の画像が4枚"))
            assertFalse(text.contains("private"))
            assertFalse(text.contains("未実行"))
        }
    }

    @Test fun partialWriteAndVerifiedImageAreDifferent() {
        assertTrue(manualImportHandoff(SeaArtCopyGuard.STARTED).contains("一部"))
        assertTrue(manualImportHandoff("image_saved").contains("未完了"))
        assertTrue(manualImportHandoff("imported").contains("4枚を保存しました"))
    }
}
