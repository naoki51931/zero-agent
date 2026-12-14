package com.zeroagent.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class XSearchNavigationTest {
    private val nav = XSearchNavigation

    @Test fun retriesAreGloballyBounded() = runBlocking {
        var clicks = 0
        val result = nav.prepare({ true }, { XSearchNavigation.Screen.OTHER_X },
            { clicks++; false }, { error("Back needs matching previous results") }, {})
        assertEquals(XSearchNavigation.Outcome.EXHAUSTED, result)
        assertEquals(3, clicks)
    }

    @Test fun cancellationDuringWaitPreventsFurtherObservationsAndActions() = runBlocking {
        var active = true
        var observations = 0
        var clicks = 0
        val result = nav.prepare({ active },
            { observations++; XSearchNavigation.Screen.PREVIOUS_RESULTS },
            { clicks++; false }, { error("Cancelled") }, { active = false })
        assertEquals(XSearchNavigation.Outcome.CANCELLED, result)
        assertEquals(1, clicks)
        assertEquals(1, observations)
    }

    @Test fun blockedOrWrongWindowNeverReceivesAction() = runBlocking {
        val result = nav.prepare({ true }, { XSearchNavigation.Screen.STOP },
            { error("Unsafe click") }, { error("Unsafe Back") }, { error("Unexpected wait") })
        assertEquals(XSearchNavigation.Outcome.BLOCKED, result)
    }

    @Test fun confirmedPreviousResultsMayUseBackOnceThenReobserve() = runBlocking {
        var clicks = 0
        var backs = 0
        val result = nav.prepare({ true }, {
            if (backs > 0) XSearchNavigation.Screen.EDITABLE else XSearchNavigation.Screen.PREVIOUS_RESULTS
        }, { clicks++; false }, { backs++; true }, {})
        assertEquals(XSearchNavigation.Outcome.READY, result)
        assertEquals(2, clicks)
        assertEquals(1, backs)
    }
}
