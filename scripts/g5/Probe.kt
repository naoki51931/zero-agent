package com.zeroagent.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo as Node
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

private const val state = "seaartPendingState"
private val old = List(4) { "previous$it" }
private val fresh = List(4) { "newasset$it" }

// Only the test oracle knows ownership. Never supply it to the application.
private suspend fun replay(dir: File, mode: String, delay: Int): List<String> {
    memory = Memory(dir)
    var service = AccessibilityService()
    val store = CharacterDraftStore(service)
    val id = store.add(JSONObject().put("prompt", "same landscape"))
    val p = LocalSettings.values.apply {
        clear()
        put(state, "awaiting_generate")
        put("seaartPendingId", id)
        put("seaartPendingPrompt", "same landscape")
        put("seaartPendingSince", System.currentTimeMillis().toString())
        put("seaartDownloadTree", "tree")
    }
    val events = mutableListOf<String>()
    var selected = ""
    suspend fun frame(ids: List<String> = old, busy: Boolean = false, detail: String? = null) {
        fun image(key: String): Node {
            val text = when (key) {
                "missing" -> "Image"
                "fake" -> "https://seaart.ai.invalid/output/newasset0.png"
                else -> "https://seaart.ai/output/$key.png"
            }
            return Node(text, className = "Image") {
                events += "open:$key"
                selected = key
                true
            }
        }
        val nodes = if (detail == null) listOf(
            Node("Generate x4 credits") {
                check(p[state] == "generation_submission_unknown")
                events += "submit"
                (mode != "reject").also { if (it) events += "accepted" }
            },
            Node("生成結果", ids.map(::image), collectionInfo = Node.Collection(ids.size)),
            Node(if (busy) "生成中" else "")
        ) else listOf(image(detail), Node("Download") {
            check(p[state] == "download_intent_unknown")
            events += "dl:$detail"
            mode != "dlUnknown"
        })
        service.rootInActiveWindow = Node("SeaArt /create/image", nodes)
        SeaArtAndroidFlow(service).advance()
    }
    frame()
    repeat(delay) { frame() }
    val round = when (mode) {
        "one" -> fresh.take(1)
        "five" -> fresh + "newasset5"
        "duplicate" -> fresh + fresh.first()
        "reuse" -> fresh.drop(1) + old.first()
        "missing", "fake" -> listOf(mode) + fresh.drop(1)
        "old" -> emptyList()
        "offscreen" -> List(4) { "archived$it" }
        else -> fresh
    }
    val grid = if (mode == "replace") fresh else old + round
    if (mode == "early") frame(grid)
    if (mode != "noBusy") frame(if (mode in listOf("early","simultaneous")) grid else old, true)
    if (mode == "resume") {
        service.rootInActiveWindow = null
        SeaArtAndroidFlow(service).advance()
        service = AccessibilityService()
    }
    if (mode == "timeout") p["seaartPendingSince"] = "1"
    if (mode == "stop") p[state] = ""
    repeat(4) { index ->
        if (p[state] == "awaiting_download") frame(grid)
        if (p[state] != "awaiting_download_detail") return@repeat
        frame(detail = if (mode == "switch") fresh.last() else selected)
        if (p[state] != "download_requested") return@repeat
        memory.name = "$selected.png"
        memory.modified = p.getValue("seaartDownloadIntentAt").toLong() + when (mode) {
            "back" -> -1L
            "future" -> 600000L
            else -> 1L
        }
        memory.fail = mode == "copyUnknown"
        val status = SeaArtDownloadImporter.scan(service).status
        events += status
        if (status in listOf("image_saved", "imported")) {
            val row = store.list().getJSONObject(0)
            val paths = row.getJSONArray("image_paths")
            check(paths.length() == index + 1)
            check(File(paths.getString(index)).readBytes().contentEquals(memory.payload()))
            check(memory.copies.values.last().toByteArray().contentEquals(memory.payload()))
        }
    }
    val prior = events.size
    repeat(3) {
        if (mode != "switch") frame(grid)
        if (selected.isNotEmpty()) frame(detail = if (mode == "switch") fresh.last() else selected)
        val scan = SeaArtDownloadImporter.scan(service).status
        check(scan in listOf("not_pending","not_found","copy_outcome_unknown"))
        if (mode == "copyUnknown") check(scan == "copy_outcome_unknown")
    }
    check(events.size == prior)
    check(memory.creates == memory.copies.size + if (mode == "copyUnknown") 1 else 0)
    return events + p.getValue(state)
}

fun main(args: Array<String>) = runBlocking {
    val (root, version) = args
    for (delay in 0..4) {
        var control = emptyList<String>()
        for (case in listOf("normal","foreign","mixed","samePrompt","resume","offscreen","early",
            "simultaneous","one","five","old","duplicate","reuse","missing","fake","replace",
            "switch","stop","timeout","back","future","copyUnknown","reject","dlUnknown","noBusy")) {
            val events = replay(File(root, "$delay/$case"), case, delay)
            if (case == "normal") control = events
            if (case in listOf("foreign","mixed","samePrompt","resume")) check(events == control)
            val counts = listOf(events.count { it == "submit" }, events.count { it == "accepted" },
                events.count { it.startsWith("open:") }, events.count { it.startsWith("dl:") },
                events.count { it == "image_saved" || it == "imported" })
            val n = when (case) {
                "normal","foreign","mixed","samePrompt","resume","offscreen" -> 4
                "early","simultaneous","five","duplicate" -> if (version == "main") 4 else 0
                "one","reuse" -> if (version == "draft") 0 else if (case == "one") 1 else 3
                else -> 0
            }
            val dl = if (case in listOf("back","future","copyUnknown","dlUnknown")) 1 else n
            val expected = listOf(1, if (case == "reject") 0 else 1, if (case == "switch") 1 else dl, dl, n)
            println("$version $delay $case $counts ${events.last()}")
            check(counts == expected) { events.toString() }
            if (n == 4) check(events.last() == "x_post_review_pending")
        }
    }
}
