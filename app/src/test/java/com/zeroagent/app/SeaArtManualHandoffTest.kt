package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtManualHandoffTest {
    @Test fun individualAndCompleteSuccessNeverRequestHandoff() {
        for (status in listOf("image_saved", "imported", "not_pending", "not_found", "permission_needed")) {
            assertNull(status, manualImportHandoff(status))
        }
    }

    @Test fun failureUncertaintyAndMultipleCandidatesOnlyAskForInspection() {
        for (status in listOf("copy_failed", "copy_outcome_unknown", "ambiguous", "error", "unavailable")) {
            val guide = requireNotNull(manualImportHandoff(status))
            assertTrue(status, guide.endsWith(
                "再生成・再ダウンロード・再コピーはせず、既存の画面で保存先と、今回の画像が重複なく4枚そろっているかをご自身で確認してください。"
            ))
            assertEquals(status, status == "copy_failed", guide.contains("失敗"))
        }
    }
}
