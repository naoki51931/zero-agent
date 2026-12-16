package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test

class SeaArtDiagnosticTimerTest {
    private var now = 100L
    private val login = "SeaArtに手動でログインしてください。認証後に自動再開します"
    private val settings = mutableMapOf(
        "seaartPendingSince" to "100",
        "seaartPendingState" to SeaArtAuthGate.WAITING_STATE,
        "seaartLastError" to login
    )
    private val queue = mutableListOf<Pair<Runnable, Long>>()
    private val draws = mutableListOf<String>()
    private val timer = SeaArtDiagnosticTimer(
        draw = {
            seaArtDiagnostic({ key, fallback -> settings[key] ?: fallback }, now)
                .also { draws.add(it.text) }
        },
        post = { callback, delay -> queue.add(callback to now + delay) },
        remove = { callback -> queue.removeAll { it.first === callback } }
    )

    @Test fun pausedLateRenderCannotRearmAndResumeReadsClockAgain() {
        timer.refresh()
        assertTrue(draws.isEmpty())
        timer.resume()
        assertEquals("直近の操作診断: $login", draws.single())
        val old = queue.single().first
        timer.stop()
        timer.refresh()
        old.run()
        assertTrue(queue.isEmpty())
        assertEquals(1, draws.size)
        now = 900101
        timer.resume()
        assertFalse(draws.last().contains("自動再開"))
        assertTrue(queue.isEmpty())
    }

    @Test fun redrawAndResumeKeepOneDeadlineAndRejectOldCallbacks() {
        timer.resume()
        val old = queue.single().first
        timer.stop()
        now = 500
        timer.resume()
        val replaced = queue.single().first
        timer.refresh()
        val current = queue.single()
        assertEquals(900101L, current.second)
        old.run()
        replaced.run()
        assertEquals(3, draws.size)
        assertSame(current.first, queue.single().first)
        now = current.second
        queue.removeAt(0).first.run()
        assertTrue(queue.isEmpty())
        assertFalse(draws.last().contains("自動再開"))
    }

    @Test fun destructionCancelsEvenWithoutPriorPause() {
        timer.resume()
        val stale = queue.single().first
        timer.stop()
        timer.stop()
        stale.run()
        timer.refresh()
        assertTrue(queue.isEmpty())
        assertEquals(1, draws.size)
    }

    @Test fun resumeReadsChangedDiagnosisWithoutScheduling() {
        timer.resume()
        for (message in listOf("生成操作の結果が不明です。自動再送は行いません", "創作タブが画面下部で見つかりません")) {
            timer.stop()
            settings["seaartLastError"] = message
            timer.resume()
            assertEquals("直近の操作診断: $message", draws.last())
            assertTrue(queue.isEmpty())
        }
    }
}
