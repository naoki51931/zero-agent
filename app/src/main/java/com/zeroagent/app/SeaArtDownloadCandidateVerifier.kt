package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence.Asset
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Outcome

/** Check filename ambiguity against the entire grid, including older results. */
internal object SeaArtDownloadCandidateVerifier {
    fun uniqueDownloadCandidate(outcome: Outcome, grid: Grid?): Asset? =
        outcome.assets.firstOrNull { candidate ->
            grid?.assets?.filterNotNull()?.filter { it.fileName == candidate.fileName }
                ?.map { it.id }?.distinct()?.size == 1
        }
}
