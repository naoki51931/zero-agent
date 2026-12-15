package com.zeroagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class OperationDiagnosticTest {
    @Test fun unverifiedOperationsOnlyProduceDiagnostics() {
        assertEquals("failed", operationDiagnostic(false, false))
        assertEquals("failed", operationDiagnostic(false, true))
        assertEquals("no_change", operationDiagnostic(true, false))
        assertEquals("screen_changed", operationDiagnostic(true, true))
    }
}
