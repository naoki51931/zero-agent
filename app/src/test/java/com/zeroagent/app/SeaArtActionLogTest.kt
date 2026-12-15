package com.zeroagent.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executors

class SeaArtActionLogTest {
    private var now = 123L
    private var stored = "" to ""
    private fun log() = SeaArtActionLog({ stored }, { value, stamp -> stored = value to stamp }, { now })

    @Test fun emptyStartReplaceAndClear() {
        assertEquals("", log().display())
        log().append("")
        assertEquals("" to "", stored)
        assertTrue(log().replace("first"))
        log().append(" second")
        assertEquals("first second", log().display())
        assertTrue(log().replace("new"))
        assertEquals("new", log().display())
        assertTrue(log().replace(""))
        assertEquals("" to "", stored)
    }

    @Test fun legacyTextAndFixedExpiryAcrossInstances() {
        stored = "旧形式\n" to ""
        assertEquals("旧形式\n", log().display())
        now += SeaArtActionLog.LIFETIME - 1
        log().append("a")
        assertEquals("旧形式\na", log().display())
        now++
        assertEquals("", log().display())
        assertEquals("" to "", stored)
        log().append("old")
        now += SeaArtActionLog.LIFETIME + 1
        log().append("fresh")
        assertEquals("fresh", log().display())
        now--
        assertEquals("", log().display())
    }

    @Test fun byteBoundaryAndWholeSurrogates() {
        val full = "界".repeat(8192)
        assertEquals(SeaArtActionLog.MAX_BYTES, full.toByteArray().size)
        stored = full to ""
        assertEquals(full, log().display())
        log().append("a")
        assertEquals(full.drop(1) + "a", stored.first)
        val justUnder = "界".repeat(8191) + "ab"
        log().replace("😀" + justUnder)
        assertEquals(justUnder, stored.first)
        log().replace("a".repeat(12001))
        assertEquals(12000, stored.first.length)
        log().append("😀".repeat(6001))
        assertEquals("😀".repeat(6000), stored.first)
        log().append("b")
        assertEquals("😀".repeat(5999) + "b", stored.first)
    }

    @Test fun independentWritersAndReadersShareOneLock() {
        val pool = Executors.newFixedThreadPool(6)
        try {
            val jobs = (1..200).map { id ->
                pool.submit {
                    log().append("$id\n")
                    assertTrue(log().display()!!.endsWith("\n"))
                }
            }
            jobs.forEach { it.get() }
            assertEquals((1..200).toList(), stored.first.trim().lines().map { it.toInt() }.sorted())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun diagnosticErrorsDoNotCancelGuardedStepOrRetryDispatch() {
        val failed = SeaArtActionLog({ "legacy" to "" }, { _, _ -> throw IOException() })
        val unreadable = SeaArtActionLog({ throw IOException() }, { _, _ -> fail() })
        assertEquals("legacy", failed.display())
        assertNull(unreadable.display())
        assertFalse(failed.replace("start"))
        var state = "ready"
        var calls = 0
        val step = SeaArtIrreversibleStep({ state }, { state = it.last().second; true }, { state = it })
        fun attempt() = step.run(setOf("ready"), "pending", "accepted") {
            unreadable.append("before")
            calls++
            failed.append("after")
            true
        }
        assertEquals(true, attempt())
        assertEquals("accepted", state)
        assertNull(attempt())
        assertEquals(1, calls)
    }

    @Test fun failuresShareNormalRetentionWithoutRewritingHistory() {
        val mock = "MOCK_BODY\r\n/mock/path"
        val previous = "Chrome起動失敗: MockPrivate\\n正常\n"
        stored = previous to ""
        log().append(SeaArtLogFailure.LAUNCH.line(SecurityException(mock)))
        now += SeaArtActionLog.LIFETIME - 1
        log().append(SeaArtLogFailure.ADVANCE.line(IOException(mock)))
        val expected = previous + "Chrome起動失敗: 権限エラー\\nSeaArt advance error: 入出力エラー\\n"
        assertEquals(expected, log().display())
        assertEquals(expected to "123", stored)
        now++
        log().append(SeaArtLogFailure.ADVANCE.line(Exception(mock)))
        assertEquals("SeaArt advance error: 操作エラー\\n", log().display())
        assertTrue(log().replace(""))
        assertEquals("" to "", stored)
    }

    @Test fun bothFailureLinesFitAtCapacityWithoutInspectingException() {
        class MockPrivate : Exception("MOCK_BODY", IOException("MOCK_CAUSE")) {
            override val message: String get() = error("message accessed")
            override fun toString(): String = error("toString accessed")
        }
        val full = "界".repeat(8192)
        log().replace(full)
        log().append(SeaArtLogFailure.LAUNCH.line(MockPrivate()))
        log().append(SeaArtLogFailure.ADVANCE.line(MockPrivate()))
        val suffix = "Chrome起動失敗: 操作エラー\\nSeaArt advance error: 操作エラー\\n"
        assertEquals(full.drop((suffix.toByteArray().size + 2) / 3) + suffix, log().display())
    }
}
