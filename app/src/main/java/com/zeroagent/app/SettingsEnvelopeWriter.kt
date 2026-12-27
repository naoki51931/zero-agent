package com.zeroagent.app

import java.io.OutputStream

internal fun writeSettingsEnvelope(serialize: () -> String, open: () -> OutputStream?) {
    // Opening in "wt" mode may truncate the destination immediately.
    val bytes = serialize().toByteArray(Charsets.UTF_8)
    writeSettingsEnvelope(bytes, open)
}

internal fun writeSettingsEnvelope(bytes: ByteArray, open: () -> OutputStream?) {
    require(bytes.size <= BackupV1.limit)
    open()?.use { it.write(bytes) } ?: error("保存先を開けません")
}
