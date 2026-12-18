package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticSaveTest {
    private enum class Output { OK, NULL, OPEN_ERROR, WRITE_ERROR, CLOSE_ERROR }

    @Test fun localCompleted() = checkOutputs(true)

    @Test fun localFailed() = checkOutputs(false)

    private fun checkOutputs(localOk: Boolean) {
        val fake = "FAKE_SECRET /fake"
        for (mode in Output.values()) {
            var closes = 0
            val stream = object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    if (mode == Output.WRITE_ERROR) throw IOException(fake)
                    super.write(bytes, offset, length)
                }

                override fun close() {
                    closes++
                    if (mode == Output.CLOSE_ERROR) throw IOException(fake)
                }
            }
            val result = diagnosticSaveMessage(
                local = { if (!localOk) throw IOException(fake) },
                shared = {
                    when (mode) {
                        Output.NULL -> null
                        Output.OPEN_ERROR -> throw SecurityException(fake)
                        else -> stream
                    }
                },
                payload = fake
            )
            val expected = when {
                mode == Output.OK && localOk -> "診断ログを端末内と共有領域に保存しました"
                mode == Output.OK -> "診断ログの保存を確認できたのは共有領域のみです"
                localOk -> "診断ログの保存を確認できたのは端末内のみです"
                else -> "診断ログの保存先を確認できませんでした"
            }
            assertEquals(mode.name, expected, result)
            assertEquals(if (mode == Output.NULL || mode == Output.OPEN_ERROR) 0 else 1, closes)
            if (mode == Output.OK) assertEquals(fake, stream.toString("UTF-8"))
        }
    }
}
