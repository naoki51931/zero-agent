package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupExportResultTest {
    private val fake = "content://mock.invalid/doc/FAKE-769/mock-only.json"

    private fun export(stream: OutputStream) = backupExportResult("調査DB") {
        stream.use { it.write(1) }
        "保存しました"
    }

    @Test fun writeFailureHidesDestination() {
        val result = export(object : OutputStream() {
            override fun write(b: Int) = throw IOException(fake)
        })
        assertEquals("調査DBの書き出しに失敗しました。保存先を確認してください。", result)
    }

    @Test fun closeFailureDoesNotReportSuccess() {
        val result = export(object : ByteArrayOutputStream() {
            override fun close() = throw IOException(fake)
        })
        assertEquals("調査DBの書き出しに失敗しました。保存先を確認してください。", result)
    }

    @Test fun unknownFailureDoesNotGuessCause() {
        for (label in listOf("調査ZIP", "設定バックアップ")) {
            val result = backupExportResult(label) { error(fake) }
            assertEquals("${label}の書き出しに失敗しました。保存先を確認してください。", result)
        }
    }

    @Test fun completedExportKeepsSuccessMessage() {
        assertEquals("保存しました", export(ByteArrayOutputStream()))
    }
}
