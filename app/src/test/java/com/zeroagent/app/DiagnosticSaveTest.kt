package com.zeroagent.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.json.JSONObject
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
            var payload = ""
            val outputs = DiagnosticOutputs(
                local = { payload = it; if (!localOk) throw IOException(fake) },
                shared = {
                    when (mode) {
                        Output.NULL -> null
                        Output.OPEN_ERROR -> throw SecurityException(fake)
                        else -> stream
                    }
                }
            )
            val result = outputs.manualSaveTest(29)
            val rows = payload.trimEnd().lines().map { JSONObject(it) }
            assertEquals(listOf("log_initialized", "manual_save_test"), rows.map { it.getString("event") })
            assertTrue(rows.all { it.length() == 3 && it.getString("detail") == "" && it.getLong("at") > 0 })
            assertFalse(payload.contains(fake))
            val expected = when {
                mode == Output.OK && localOk -> "診断ログを端末内と共有領域に保存しました"
                mode == Output.OK -> "診断ログの保存を確認できたのは共有領域のみです"
                localOk -> "診断ログの保存を確認できたのは端末内のみです"
                else -> "診断ログの保存先を確認できませんでした"
            }
            assertEquals(mode.name, expected, result)
            assertEquals(if (mode == Output.NULL || mode == Output.OPEN_ERROR) 0 else 1, closes)
            if (mode == Output.OK || mode == Output.CLOSE_ERROR) assertEquals(payload, stream.toString("UTF-8"))
        }
    }
    @Test fun legacyNeverOpensShared() {
        for (ok in listOf(true, false)) {
            val outputs = DiagnosticOutputs({ if (!ok) error("FakeSecret") }, { throw AssertionError() })
            assertEquals(if (ok) SaveStatus.LOCAL.message else SaveStatus.UNKNOWN.message,
                outputs.manualSaveTest(28))
        }
    }

    @Test fun normalRecordFiltersBothCopiesAndBoundsHistory() {
        var local = ""
        var shared = ByteArrayOutputStream()
        var writes = 0
        val log = XDiagnosticLog(DiagnosticOutputs({ local = it; writes++ },
            { ByteArrayOutputStream().also { shared = it } }))
        assertEquals(1, writes)
        log.record("FakeSecret")
        assertEquals(1, writes)
        val secret = "FakeException: Bearer FakeSecret https://example.invalid/ 投稿本文"
        log.record("research_stopped", "exception=$secret")
        log.record("vision_error", secret)
        log.record("candidates", "page=1; count=2 $secret")
        assertEquals(local, shared.toString("UTF-8"))
        assertEquals(listOf("", "exception", "", ""),
            local.trimEnd().lines().map { JSONObject(it).getString("detail") })
        assertFalse(local.contains("Fake"))
        repeat(601) { log.record("search_input_retry", "attempt=$it") }
        assertEquals(local, shared.toString("UTF-8"))
        val lines = local.trimEnd().lines()
        assertEquals(600, lines.size)
        assertEquals("attempt=1", JSONObject(lines.first()).getString("detail"))
        assertEquals("attempt=600", JSONObject(lines.last()).getString("detail"))
    }

    @Test fun normalLocalIsBestEffortButSharedFailuresPropagateSafely() {
        for (mode in Output.values()) {
            var initializing = true
            val log = XDiagnosticLog(DiagnosticOutputs({ throw IOException("FakeSecret") }, {
                when {
                    initializing -> ByteArrayOutputStream()
                    mode == Output.NULL -> null
                    mode == Output.OPEN_ERROR -> throw IOException("FakeSecret")
                    else -> object : ByteArrayOutputStream() {
                        override fun write(bytes: ByteArray, offset: Int, length: Int) {
                            if (mode == Output.WRITE_ERROR) throw IOException("FakeSecret")
                            super.write(bytes, offset, length)
                        }
                        override fun close() {
                            if (mode == Output.CLOSE_ERROR) throw IOException("FakeSecret")
                        }
                    }
                }
            }))
            initializing = false
            val failure = runCatching { log.record("invalid_query") }.exceptionOrNull()
            if (mode == Output.OK) assertNull(failure)
            else assertEquals("診断ログを保存できませんでした", failure?.message)
        }
    }
}
