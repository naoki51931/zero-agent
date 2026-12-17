package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DraftCompletionMessageTest {
    @Test fun finalStateSelectsExactMessageRegardlessOfImageCount() {
        assertEquals(
            "画像生成・保存が完了しました。X投稿用の画像と文章を確認してください。",
            draftCompletionMessage("x_post_review_pending")
        )
    }

    @Test fun partialDownloadAndBetweenSetsDoNotShowCompletion() {
        assertNull(draftCompletionMessage("awaiting_download"))
        assertNull(draftCompletionMessage("awaiting_generate"))
    }

    @Test fun missingLegacyStateAndReviewStatusDoNotImplyCompletion() {
        assertNull(draftCompletionMessage(""))
        assertNull(draftCompletionMessage("ready_for_post_review"))
    }

    @Test fun unknownAndMalformedStatesDoNotShowCompletion() {
        for (state in listOf(
            "generation_result_unknown", "download_result_unknown", "copy_outcome_unknown",
            "other", "x_post_review_pending ", "X_POST_REVIEW_PENDING"
        )) {
            assertNull(state, draftCompletionMessage(state))
        }
    }
}
