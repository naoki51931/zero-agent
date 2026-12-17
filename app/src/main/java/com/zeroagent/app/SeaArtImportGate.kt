package com.zeroagent.app

/** A null result permits file verification only. It never certifies a saved image. */
internal object SeaArtImportGate {
    private val assetHash = Regex("[0-9a-f]{64}")

    fun refusal(
        id: String, state: String, since: Long, expectedName: String, assetId: String,
        requested: String, reservation: String, saved: Int?
    ): String? {
        if (id.isBlank() || state != "download_requested" || since <= 0L ||
            expectedName.isBlank() || assetId.isBlank()) return "not_pending"
        val ids = requested.split(',')
        if (assetId !in ids) return "not_pending"

        // Dispatch appends one ID and clears the prior reservation before each download.
        if (reservation.isNotEmpty() || ids.size !in 1..4 || saved != ids.size - 1 ||
            ids.last() != assetId || ids.any { !assetHash.matches(it) } || ids.distinct().size != ids.size
        ) return "copy_outcome_unknown"
        return null
    }
}
