package com.zeroagent.app

import java.io.OutputStream

internal enum class SaveStatus(val message: String) {
    BOTH("診断ログを端末内と共有領域に保存しました"),
    LOCAL("診断ログの保存を確認できたのは端末内のみです"),
    SHARED("診断ログの保存を確認できたのは共有領域のみです"),
    UNKNOWN("診断ログの保存先を確認できませんでした")
}

internal class DiagnosticOutputs(
    val local: (String) -> Unit,
    val shared: () -> OutputStream?
) {
    fun writeShared(payload: String) {
        val output = shared() ?: error("Cannot write diagnostic log")
        output.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
    }

    fun manualSaveTest(api: Int): String {
        val rows = DiagnosticRows()
        rows.append("manual_save_test", "")
        val payload = rows.payload()
        val localSaved = completed { local(payload) }
        val sharedSaved = api >= 29 && completed { writeShared(payload) }
        return when {
            localSaved && sharedSaved -> SaveStatus.BOTH
            localSaved -> SaveStatus.LOCAL
            sharedSaved -> SaveStatus.SHARED
            else -> SaveStatus.UNKNOWN
        }.message
    }

    private fun completed(write: () -> Unit): Boolean = try {
        write()
        true
    } catch (_: Exception) {
        false
    }
}

private class DiagnosticRows {
    private val entries = ArrayDeque<String>()

    init {
        append("log_initialized", "")
    }

    fun append(event: String, detail: String): Boolean {
        val row = XDiagnosticEvent.row(System.currentTimeMillis(), event, detail) ?: return false
        entries.addLast(row)
        if (entries.size > 600) entries.removeFirst()
        return true
    }

    fun payload() = entries.joinToString("\n", postfix = "\n")
}

internal class XDiagnosticLog(private val outputs: DiagnosticOutputs) {
    private val rows = DiagnosticRows()

    init {
        flush()
    }

    @Synchronized
    fun record(event: String, detail: String = "") {
        if (rows.append(event, detail)) flush()
    }

    private fun flush() {
        val payload = rows.payload()
        runCatching { outputs.local(payload) }
        // Preserve the caller's stop-on-shared-failure behavior without exposing provider details.
        try {
            outputs.writeShared(payload)
        } catch (_: Exception) {
            error("診断ログを保存できませんでした")
        }
    }
}
