package com.zeroagent.app

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bounded, diagnostic-only event log in Downloads/ZeroAgent; never stores credentials or screen text. */
class XResearchLog private constructor(private val context: Context, manual: Boolean) {
    constructor(context: Context) : this(context, false)

    companion object {
        internal fun manualSaveTest(context: Context): String = try {
            val log = XResearchLog(context, true)
            // Both destinations must be judged on the same test payload.
            log.append("manual_save_test", "")
            val payload = log.payload()
            diagnosticSaveMessage(
                local = { log.fallback.writeText(payload) },
                shared = {
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        context.contentResolver.openOutputStream(log.uri, "wt")
                    } else null
                },
                payload = payload
            )
        } catch (_: Exception) {
            SaveStatus.UNKNOWN.message
        }
    }

    private val entries = mutableListOf<String>()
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

    init {
        // Create a visible file immediately, even if validation stops the research before launch.
        if (manual) append("log_initialized", "") else record("log_initialized")
    }

    @Synchronized
    fun record(event: String, detail: String = "") {
        append(event, detail)
        runCatching { fallback.writeText(payload()) }
        flush()
    }

    private fun payload() = entries.joinToString("\n") + "\n"

    private fun append(event: String, detail: String) {
        val row = JSONObject().put("at", System.currentTimeMillis())
            .put("event", event.take(80)).put("detail", detail.take(240)).toString()
        entries.add(row)
        if (entries.size > 600) entries.removeAt(0)
    }

    @Synchronized
    private fun flush() {
        context.contentResolver.openOutputStream(uri, "wt")?.use { stream ->
            stream.write((entries.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8))
        } ?: error("Cannot write diagnostic log")
    }

    fun location(): String = "Downloads/ZeroAgent/" + name
}
