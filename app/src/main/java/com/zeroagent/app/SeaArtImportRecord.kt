package com.zeroagent.app

/** Settings consumed before the importer looks up local documents. */
internal class SeaArtImportRecord private constructor(
    val id: String, private val state: String, val since: Long,
    val expectedName: String, val assetId: String, private val requested: String,
    private val reservation: String?, val rawCount: String?, val tree: String
) {
    // Only the canonical strings written by the app are valid before a copy.
    private val saved = rawCount?.takeIf { it in listOf("0", "1", "2", "3") }?.toInt()

    fun recordSavedImage(get: (String) -> String?, put: (String, String) -> Unit): Int? {
        if (get(COUNT) != rawCount) return null
        val count = checkNotNull(saved) + 1
        put(COUNT, count.toString())
        if (count == 4) resetRound(put)
        return count
    }

    fun refusal(): String? {
        SeaArtImportGate.refusal(
            id, state, since, expectedName, assetId, requested, reservation.orEmpty(), saved
        )?.let { return it }
        // A download intent explicitly clears the reservation.
        if (reservation == null) return "copy_outcome_unknown"
        return if (tree.isBlank()) "permission_needed" else null
    }

    companion object {
        private const val COUNT = "seaartImagesInRound"

        fun resetRound(put: (String, String) -> Unit) = put(COUNT, "0")

        fun read(get: (String) -> String?) = SeaArtImportRecord(
            get("seaartPendingId").orEmpty(), get("seaartPendingState").orEmpty(),
            get("seaartDownloadIntentAt")?.toLongOrNull() ?: 0L,
            get("seaartExpectedDownloadName").orEmpty(), get("seaartSelectedAssetId").orEmpty(),
            get("seaartRequestedAssetIds").orEmpty(), get("seaartImportReservation"),
            get(COUNT), get("seaartDownloadTree").orEmpty()
        )
    }
}
