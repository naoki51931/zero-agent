package com.zeroagent.app

import com.zeroagent.app.SeaArtCopyGuard as Guard

/** Grant restoration cannot authorize a copy or erase a write reservation. */
internal object SeaArtImportPolicy {
    const val RESELECT_PROOF = "copy_prepared_permission_pending"
    const val READY = "local_recheck_required"
    const val BLOCKED = "download_evidence_conflict"
    const val RECORD = "seaartDownloadRequest"

    fun waiting(state: String, reservation: String): String? {
        if (reservation.isNotEmpty()) return null
        return when (state) {
            Guard.REQUEST, READY, LOCAL_PENDING -> LOCAL_PENDING
            Guard.PREPARED, RESELECT_PROOF -> RESELECT_PROOF
            else -> null
        }
    }

    fun selected(state: String, proof: String, reservation: String): String? {
        if (reservation.isNotEmpty()) return null
        return when (state) {
            LOCAL_PENDING -> READY.takeIf { proof.isEmpty() }
            RESELECT_PROOF -> Guard.PREPARED.takeIf { proof.isNotBlank() }
            else -> null
        }
    }

    fun permits(state: String, request: String, recorded: String, reservation: String,
                proof: String, choice: String?, manualRequest: String?, access: FolderAccess): Boolean {
        if (access != FolderAccess.READY || !SeaArtFolder.matches(request, recorded, reservation)) return false
        if (manualRequest != null && manualRequest != recorded) return false
        return when (state) {
            Guard.PREPARED -> manualRequest == null && Guard.allowed(state, reservation, proof, choice)
            Guard.REQUEST, READY -> SeaArtFolder.canScan(state, manualRequest != null) &&
                Guard.allowed(Guard.REQUEST, reservation, proof, choice)
            else -> false
        }
    }
}
