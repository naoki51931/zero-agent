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

    private fun export(target: OutputStream?) =
        backupExportMessage(target, "失敗") { stream ->
            writeResearchBackup(source) { stream }
            "完了"
        }

    @Test fun cancellationReplacesSuccessWithoutOpeningDestination() {
        val destination = ByteArrayOutputStream()
        var message = export(destination)
        assertEquals("完了", message)
        assertArrayEquals(source, destination.toByteArray())
        message = backupExportMessage<OutputStream>(null, "失敗") {
            throw AssertionError("Unexpected export")
        }
        assertEquals("バックアップの保存をキャンセルしました", message)
        assertArrayEquals(source, destination.toByteArray())
    }

    private class FakeDestination(val failAt: Int) : OutputStream() {
        val data = ByteArrayOutputStream()
        var closes = 0
        override fun write(b: Int) {
            if (data.size() == failAt) throw IOException("partial")
            data.write(b)
        }
        override fun close() {
            closes++
            if (failAt == -1) throw IOException("close")
        }
    }

    @Test fun interruptedNewDocumentLeavesSourceAndSeparateBackupIntact() {
        val old = ByteArrayOutputStream().apply { write(previous) }
        val target = FakeDestination(3)
        assertEquals("失敗: partial", export(target))
        assertEquals(1, target.closes)
        assertArrayEquals(source.copyOf(3), target.data.toByteArray())
        assertArrayEquals(previous, old.toByteArray())
        assertArrayEquals("""{"mock":2}""".toByteArray(), source)
    }

    @Test fun closeFailureAfterAllBytesStillFails() {
        val target = FakeDestination(-1)
        assertEquals("失敗: close", export(target))
        assertEquals(1, target.closes)
        assertArrayEquals(source, target.data.toByteArray())
    }

    @Test fun truncatingProviderCanLosePreviousContentEvenWhenFailureIsReported() {
        val target = FakeDestination(3)
        target.data.write(previous)
        val message = backupExportMessage(target, "失敗") {
            writeResearchBackup(source) {
                it.data.reset() // Model a provider truncating on open("wt").
                it
            }
            "完了"
        }
        assertEquals("失敗: partial", message)
        assertArrayEquals(source.copyOf(3), target.data.toByteArray())
    }
}
