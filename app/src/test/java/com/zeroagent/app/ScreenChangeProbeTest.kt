package com.zeroagent.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenChangeProbeTest {
    private class Fixture(val frames: List<String?>, val cancelAt: Int, val failAt: Int) {
        val events = mutableListOf<String>()
        var reads = 0

        suspend fun delay(ms: Long) {
            events += "wait $ms"
            if (reads + 1 == cancelAt) throw CancellationException("cancel")
        }

        fun screenFingerprint(): String? {
            events += "read"
            if (++reads == failAt) error("read failed")
            return frames.getOrNull(reads - 1)
        }

        // ChromeAssistService.kt:1263–1271, e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c
        suspend fun screenChanged(before: String?): Boolean {
            if (before == null) return false
            repeat(8) {
                delay(450)
                val after = screenFingerprint()
                if (after != null && after != before) return true
            }
            return false
        }
    }

    private data class Case(
        val name: String,
        val expected: String,
        val reads: Int,
        val frames: List<String?> = emptyList(),
        val before: String? = "A",
        val cancelAt: Int = 0,
        val failAt: Int = 0
    )

    private suspend fun compareCase(c: Case, original: Boolean): Pair<String, List<String>> {
        val ui = Fixture(c.frames, c.cancelAt, c.failAt)
        val outcome = try {
            val changed = if (original) ui.screenChanged(c.before)
                else ScreenChangeProbe.awaitChange(c.before, ui::delay, ui::screenFingerprint)
            changed.toString()
        } catch (e: CancellationException) {
            "cancelled"
        } catch (e: IllegalStateException) {
            e.message.orEmpty()
        }
        return outcome to ui.events
    }

    @Test fun compareWithOriginal() = runBlocking {
        val cases = listOf(
            Case("missing baseline", "false", 0, before = null),
            Case("first change stops polling", "true", 1, listOf("B", "C")),
            Case("temporary absence", "true", 3, listOf(null, "A", "B")),
            Case("last chance", "true", 8, List(7) { "A" } + "B"),
            Case("stale repeats then too late", "false", 8, List(8) { "A" } + "B"),
            Case("unavailable", "false", 8),
            Case("read failure", "read failed", 2, failAt = 2),
            Case("cancel before first read", "cancelled", 0, cancelAt = 1),
            Case("cancel during retry", "cancelled", 1, cancelAt = 2)
        )
        for (c in cases) {
            val trace = buildList {
                repeat(c.reads) { add("wait 450"); add("read") }
                if (c.cancelAt != 0) add("wait 450")
            }
            val baseline = compareCase(c, true)
            assertEquals(c.name, c.expected to trace, baseline)
            assertEquals(c.name, baseline, compareCase(c, false))
        }
    }
}
