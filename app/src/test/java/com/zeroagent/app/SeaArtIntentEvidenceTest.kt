package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtIntentEvidenceTest {
    @Test fun dispatchOutcomeCannotBeInferredFromDurableIntent() {
        val state = "seaartPendingState"
        val before = mapOf(state to "awaiting_generate", "seaartPendingId" to "fixture")
        val intent = before + mapOf(state to "generation_submission_unknown", "seaartPendingSince" to "100")

        // Capture only the synchronous record. The accept callback is a separate write.
        for (response in listOf(false, true)) {
            var durable = before
            var accepted: String? = null
            val step = SeaArtIrreversibleStep(
                readState = { durable.getValue(state) },
                persist = { durable = durable + it.toMap(); true },
                accept = { accepted = it }
            )
            val result = step.run(
                setOf("awaiting_generate"), "generation_submission_unknown", "awaiting_download",
                "seaartPendingSince" to "100"
            ) {
                assertEquals(intent, durable)
                response
            }
            assertEquals(response, result)
            assertEquals(if (response) "awaiting_download" else null, accepted)
            assertEquals(intent, durable)
        }
    }
}
