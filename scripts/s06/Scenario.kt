package com.zeroagent.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo as Node

private const val state = "seaartPendingState"
private val old = listOf("previous1")
private val four = (1..4).map { "newasset$it" }

private class Screen {
    val data = LocalSettings.values.apply {
        clear()
        put(state, "awaiting_generate")
        put("seaartPendingSince", System.currentTimeMillis().toString())
    }
    val service = AccessibilityService()
    val flow = SeaArtAndroidFlow(service)
    val actions = mutableListOf<String>()

    fun image(name: String) = Node("https://seaart.ai/output/$name.png", className = "Image") {
        actions.add(name)
    }

    suspend fun frame(ids: List<String> = old, busy: Boolean = false, detail: String? = null) {
        val controls = if (detail != null) listOf(image(detail), Node("Download") { actions.add("DL") })
        else listOf(
            Node("Generate x4 credits") { actions.add("submit") },
            Node("生成結果", ids.map(::image), collectionInfo = Node.Collection(ids.size)),
            Node(if (busy) "生成中" else "")
        )
        service.rootInActiveWindow = Node("SeaArt /create/image", controls)
        flow.advance()
    }
}

suspend fun main() {
    for (case in listOf("missing", "missed flash", "same", "stop", "timeout", "delayed", "early", "simultaneous", "partial", "extra")) {
        with(Screen()) {
            frame()
            check(data[state] == "awaiting_download" && actions == listOf("submit")) { data.toString() }
            frame()
            when (case) {
                "missed flash" -> {
                    service.rootInActiveWindow = null
                    flow.advance() // No sample during the transient busy frame.
                }
                "same", "partial", "extra" -> frame(busy = true)
                "stop" -> data[state] = ""
                "timeout" -> data["seaartPendingSince"] = "1"
                "delayed" -> {
                    frame()
                    frame(busy = true)
                    for (id in four) {
                        frame(old + four)
                        frame(detail = id)
                        check(data[state] == "download_requested")
                        // Simulate only the importer's return to the grid.
                        if (id != four.last()) data[state] = "awaiting_download"
                    }
                    check(actions == listOf("submit") + four.flatMap { listOf(it, "DL") })
                    println("$case $actions")
                    return@with
                }
                "simultaneous" -> frame(old + four, busy = true)
                "early" -> {
                    frame(old + four)
                    frame(old + four, busy = true)
                }
            }
            val ids = when (case) {
                "same" -> old
                "partial" -> old + four.take(1)
                "extra" -> old + four + "otherjob1"
                else -> old + four
            }
            frame(ids)
            frame(detail = four.first())
            frame(ids)
            println("$case ${data[state]} $actions")
            check(actions == listOf("submit"))
            check(data[state] == when (case) {
                "missing", "missed flash", "timeout", "early", "simultaneous" -> "generation_result_unknown"
                "stop" -> ""
                else -> "awaiting_download"
            })
        }
    }
}
