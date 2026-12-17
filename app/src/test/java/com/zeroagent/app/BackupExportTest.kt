package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupExportTest {
    private val source = """{"mock":2}""".toByteArray()
    private val previous = """{"mock":1}""".toByteArray()

    private val privateDetail = "content://mock.invalid/doc/FAKE-769/private-only.json"
    private val failure = "調査DBの書き出しに失敗しました。"

    @Test fun preparationFailureNeverOpensDestination() {
        var opens = 0
        val message = backupExportMessage(privateDetail, "調査DB") { uri ->
            writeResearchBackup({ error(uri) }) {
                opens++
                ByteArrayOutputStream()
            }
            "完了"
        }
        assertEquals(0, opens)
        assertEquals(failure, message)
    }

    @Test fun unknownFailureNeverGuessesCauseOrExposesDetails() {
        for (label in listOf("設定バックアップ", "調査DB", "調査ZIP")) {
            for (detail in listOf(null, privateDetail)) {
                val message = backupExportMessage(privateDetail, label) { throw IOException(detail) }
                assertEquals("${label}の書き出しに失敗しました。", message)
            }
        }
    }

    private fun export(target: OutputStream?) =
        backupExportMessage(target, "調査DB") { stream ->
            writeResearchBackup({ source }) { stream }
            "完了"
        }

    @Test fun cancellationReplacesSuccessWithoutOpeningDestination() {
        val destination = ByteArrayOutputStream()
        var message = export(destination)
        assertEquals("完了", message)
        assertArrayEquals(source, destination.toByteArray())
        message = backupExportMessage<OutputStream>(null, "調査DB") {
            throw AssertionError("Unexpected export")
        }
        assertEquals("バックアップの保存をキャンセルしました", message)
        assertArrayEquals(source, destination.toByteArray())
    }

    private inner class FakeDestination(val failAt: Int) : OutputStream() {
        val data = ByteArrayOutputStream()
        var closes = 0
        override fun write(b: Int) {
            if (data.size() == failAt) throw IOException(privateDetail)
            data.write(b)
        }
        override fun close() {
            closes++
            if (failAt == -1) throw IOException(privateDetail)
        }
    }

    @Test fun interruptedNewDocumentLeavesSourceAndSeparateBackupIntact() {
        val old = ByteArrayOutputStream().apply { write(previous) }
        val target = FakeDestination(3)
        assertEquals(failure, export(target))
        assertEquals(1, target.closes)
        assertArrayEquals(source.copyOf(3), target.data.toByteArray())
        assertArrayEquals(previous, old.toByteArray())
        assertArrayEquals("""{"mock":2}""".toByteArray(), source)
    }

    @Test fun closeFailureAfterAllBytesStillFails() {
        val target = FakeDestination(-1)
        assertEquals(failure, export(target))
        assertEquals(1, target.closes)
        assertArrayEquals(source, target.data.toByteArray())
    }

    @Test fun truncatingProviderCanLosePreviousContentEvenWhenFailureIsReported() {
        val target = FakeDestination(3)
        target.data.write(previous)
        val message = backupExportMessage(target, "調査DB") {
            writeResearchBackup({ source }) {
                it.data.reset() // Model a provider truncating on open("wt").
                it
            }
            "完了"
        }
        assertEquals(failure, message)
        assertArrayEquals(source.copyOf(3), target.data.toByteArray())
    }
}
