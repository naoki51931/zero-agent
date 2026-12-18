package com.zeroagent.app

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class XResearchLog private constructor(private val context: Context, manual: Boolean) {
    constructor(context: Context) : this(context, false)

    companion object {
        internal fun manualSaveTest(context: Context): String = try {
            XResearchLog(context, true).outputs.manualSaveTest(Build.VERSION.SDK_INT)
        } catch (_: Exception) {
            SaveStatus.UNKNOWN.message
        }
    }

    private val fallback = java.io.File(context.filesDir, "x_research_latest.jsonl")
    private val session = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private val name = "zero_agent_x_research_" + session + ".jsonl"
    private val uri by lazy {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ZeroAgent")
        }
        context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create diagnostic log")
    }

    private val outputs = DiagnosticOutputs(
        local = { fallback.writeText(it) },
        shared = { context.contentResolver.openOutputStream(uri, "wt") }
    )

    // Normal research creates a visible file immediately. A manual check writes once.
    private val log = if (manual) null else XDiagnosticLog(outputs)

    fun record(event: String, detail: String = "") = checkNotNull(log).record(event, detail)

    fun location(): String = "Downloads/ZeroAgent/" + name
}
