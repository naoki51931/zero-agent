package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class ScreenshotLimitTest {
    @Test fun sdkBoundaryOnlyDeterminesApiAvailability() {
        for (sdk in 26..29) assertEquals(ScreenshotLimit.UNSUPPORTED, ScreenshotLimit.forSdk(sdk))
        for (sdk in listOf(30, 31, 35, 36)) assertNull(ScreenshotLimit.forSdk(sdk))
    }

    @Test fun callbackFailuresAreNotVersionChecks() {
        for (code in listOf(2, 6)) assertEquals(ScreenshotLimit.DENIED, ScreenshotLimit.forCallback(code))
        assertEquals(ScreenshotLimit.INTERVAL, ScreenshotLimit.forCallback(3))
        for (code in listOf(1, 4, 5, 999)) assertEquals(ScreenshotLimit.FAILED, ScreenshotLimit.forCallback(code))
        val labels = ScreenshotLimit.values().map { it.label }
        assertEquals(labels.size, labels.distinct().size)
    }
}
