package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class ObservationExpiryTest {
    @Test fun waitingForApprovalDoesNotRenewTheObservation() {
        val screen = ObservationExpiry(4, 100)
        assertTrue(screen.allows(4, 20_100))
        assertTrue(screen.allows(4, 40_100))
        assertTrue(screen.allows(4, 60_099))
        assertFalse(screen.allows(4, 60_100))
        assertFalse(screen.allows(4, 600_100))
    }

    @Test fun stopInvalidatesEvenAnImmediateResponse() {
        val screen = ObservationExpiry(4, 100)
        assertFalse(screen.allows(5, 101))
        assertFalse(screen.allows(4, 99))
    }

    @Test fun onlyNewObservationCanProceedAfterSleep() {
        val old = ObservationExpiry(4, 100)
        val fresh = ObservationExpiry(4, 600_100)
        assertFalse(old.allows(4, 600_750))
        assertTrue(fresh.allows(4, 600_750))
    }
}
