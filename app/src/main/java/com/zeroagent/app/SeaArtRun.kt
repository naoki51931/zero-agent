package com.zeroagent.app

/** Snapshot at explicit generic start, retained across re-observation and approval. */
internal data class SeaArtRun(val draftId: String, val since: String) {
    fun allowsGeneric(current: SeaArtRun, state: String, onSeaArtScreen: () -> Boolean): Boolean {
        if (current != this) return false
        val held = state.startsWith("awaiting_") || state.endsWith("_unknown") || state == "download_requested"
        return !held || !onSeaArtScreen()
    }
}
