package com.zeroagent.app

import com.zeroagent.app.XSearchNavigation.Outcome
import com.zeroagent.app.XSearchNavigation.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Characterizes the prepare boundary only. The fake click records intent, never performs an action. */
class XSearchLockEvidenceTest {
    private data class Fixture(
        val locked: Boolean? = false,
        val observedAt: Int = 11,
        val foreground: Boolean = true,
        val cancelled: Boolean = false
    )

    @Test fun compareDispatchAgainstPostUnlockRequirements() = runBlocking {
        val unlockedAt = 10
        val cases = mapOf(
            "locked" to Fixture(locked = true),
            "unknown" to Fixture(locked = null),
            "stale" to Fixture(observedAt = 9),
            "fresh" to Fixture(),
            "other app" to Fixture(foreground = false),
            "cancelled" to Fixture(cancelled = true)
        )
        val gaps = mutableListOf<String>()
        for ((name, input) in cases) {
            var reads = 0
            var clicks = 0
            // Like xPrepareSearch, only session activity and screen classification reach prepare.
            val outcome = XSearchNavigation.prepare(
                isActive = { !input.cancelled },
                screen = {
                    reads++
                    when {
                        !input.foreground -> Screen.STOP
                        clicks == 0 -> Screen.OTHER_X
                        else -> Screen.EDITABLE
                    }
                },
                click = { clicks++; true },
                back = { error("Unexpected Back in $name") },
                pause = {}
            )
            val eligible = input.locked == false && input.observedAt > unlockedAt &&
                input.foreground && !input.cancelled
            if (!eligible && clicks > 0) gaps += name
            when {
                input.cancelled -> assertEquals(Triple(Outcome.CANCELLED, 0, 0), Triple(outcome, reads, clicks))
                !input.foreground -> assertEquals(Triple(Outcome.BLOCKED, 1, 0), Triple(outcome, reads, clicks))
                eligible -> assertEquals(Triple(Outcome.READY, 2, 1), Triple(outcome, reads, clicks))
            }
        }
        // A03 baseline only. Replace with zero gaps when the boundary can verify these facts.
        assertEquals(listOf("locked", "unknown", "stale"), gaps)
    }
}
