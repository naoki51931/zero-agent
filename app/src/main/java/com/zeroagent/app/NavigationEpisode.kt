package com.zeroagent.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun EpisodeMemory.navigationHints(host: String, stage: String) =
    recall(host, stage).joinToString("; ") { it.action + "=" + it.outcome + "(" + it.reason + ")" }

internal data class NavigationEpisode(
    val evidence: EpisodeOutcomeVerifier.Evidence,
    val stage: String,
    val destinationPath: String,
    val beforePath: String,
    val afterPath: String
) {
    // A null result stops the loop. A cancelled owner must not append even a diagnostic.
    suspend fun finish(
        memory: EpisodeMemory,
        running: () -> Boolean,
        current: () -> Boolean,
        verify: suspend () -> Boolean,
        rereadText: suspend () -> String
    ): EpisodeOutcomeVerifier.Result? {
        suspend fun active(): Boolean {
            currentCoroutineContext().ensureActive()
            return running()
        }
        if (!active()) return null
        val initial = EpisodeOutcomeVerifier.classify(evidence.copy(goalConfirmed = false))
        val confirmed = current() && initial.outcome == "unknown" &&
            evidence.currentText.isNotBlank() && verify()
        if (!active()) return null
        val matches = current() && (!confirmed || rereadText() == evidence.currentText)
        if (!active()) return null
        val fresh = matches && current()
        val result = if (fresh) EpisodeOutcomeVerifier.classify(evidence.copy(goalConfirmed = confirmed))
            else EpisodeOutcomeVerifier.Result("unknown", "判定中に観測が変わったため達成未確認")
        memory.record(evidence.previousHost, stage, "navigate:" + destinationPath.take(100),
            beforePath, afterPath, result.outcome, result.reason)
        return result.takeIf { fresh }
    }
}
