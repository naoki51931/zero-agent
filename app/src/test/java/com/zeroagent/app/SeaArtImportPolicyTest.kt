package com.zeroagent.app

import com.zeroagent.app.SeaArtCopyGuard as Guard
import com.zeroagent.app.SeaArtImportPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class SeaArtImportPolicyTest {
    private fun allowed(stage: String, proof: String = "", choice: String? = null,
                        manual: String? = null, access: FolderAccess = FolderAccess.READY,
                        reservation: String = "") =
        Policy.permits(stage, "request", "request", reservation, proof, choice, manual, access)

    @Test fun pickerRequiresTwoDistinctExplicitSteps() {
        val waiting = requireNotNull(Policy.waiting(Guard.REQUEST, ""))
        assertFalse(allowed(waiting, manual = "request"))
        assertNull(Policy.selected(waiting, "unexpected", ""))
        val selected = requireNotNull(Policy.selected(waiting, "", ""))
        assertFalse(allowed(selected))
        assertFalse(allowed(selected, manual = "stale"))
        assertTrue(allowed(selected, manual = "request"))
        assertFalse(allowed(selected, manual = "request", access = FolderAccess.READ_ONLY))
        assertEquals(waiting, Policy.waiting(selected, ""))
    }

    @Test fun proofAndReservationDominateFolderChanges() {
        val waiting = requireNotNull(Policy.waiting(Guard.PREPARED, ""))
        assertFalse(allowed(waiting, "token", "token"))
        assertNull(Policy.selected(waiting, "", ""))
        assertNull(Policy.selected(waiting, "token", "legacy"))
        val selected = requireNotNull(Policy.selected(waiting, "token", ""))
        assertFalse(allowed(selected, "token", manual = "request"))
        assertFalse(allowed(selected, "token", "token", access = FolderAccess.LOST))
        assertTrue(allowed(selected, "token", "token"))
        for (stage in listOf(Guard.STARTED, Guard.INTERRUPTED, Guard.VERIFYING, Policy.BLOCKED,
                "copy_stopped", "download_intent_unknown", Guard.LOCAL)) {
            assertNull(Policy.waiting(stage, ""))
            assertNull(Policy.selected(stage, "token", ""))
            assertFalse(allowed(stage, "token", "token"))
            assertFalse(allowed(stage, manual = "request"))
        }
        for (stage in listOf(Guard.REQUEST, Guard.PREPARED, Policy.READY)) {
            assertNull(Policy.waiting(stage, "asset"))
            assertFalse(allowed(stage, reservation = "asset"))
        }
    }
}
