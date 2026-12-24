package com.zeroagent.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityNodeInfo as Node
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

fun main(args: Array<String>) = runBlocking {
    val dir = File(args.single()).apply { check(mkdirs()) }
    DocumentsContract.folder = dir
    val service = AccessibilityService(dir)
    val prefs = LocalSettings(service)
    val store = CharacterDraftStore(service)
    val flow = SeaArtAndroidFlow(service)
    val random = Random(2602)
    val start = Clock.now
    val real = System.nanoTime()
    var maxNs = 0L
    var maxSim = 0L
    var advances = 0
    var attempts = 0
    var accepted = 0
    var scans = 0
    var saves = 0
    val downloads = mutableSetOf<String>()
    var selected = ""
    var accept = true
    fun state() = prefs.get("seaartPendingState")
    fun expect(s: String) = check(state() == s) { "advance=$advances expected=$s actual=${state()}" }
    var lastReal = real
    var lastSim = start
    var peakNs = 0L
    var peakSim = 0L
    fun markTime() {
        val now = System.nanoTime()
        peakNs = maxOf(peakNs, now - lastReal)
        peakSim = maxOf(peakSim, Clock.now - lastSim)
        lastReal = now
        lastSim = Clock.now
    }
    fun begin(): String {
        markTime()
        val id = store.add(JSONObject().put("prompt", "fictional landscape"))
        // Stand in for explicit consent/start and the already verified editor.
        for (key in listOf("ImportedNames", "PostCopyUris", "XHandoffReady", "LastError"))
            prefs.put("seaart$key", "")
        prefs.put("seaartPendingId", id)
        prefs.put("seaartPendingSince", Clock.now.toString())
        prefs.put("seaartRepeatTotal", "3")
        prefs.put("seaartRepeatCompleted", "0")
        prefs.put("seaartImagesInRound", "0")
        prefs.put("seaartPendingState", "awaiting_generate")
        return id
    }
    prefs.put("seaartDownloadTree", "tree")
    suspend fun screen(images: List<String>, marker: String = "", detail: Boolean = false) {
        Clock.now += random.nextLong(100, 1200)
        val controls = if (detail) listOf(
            Node(selected, className = "Image", bounds = Rect(0, 0, 900, 1200)),
            Node("Download") {
                check(downloads.add(selected))
                true
            }
        ) else listOf(
            Node("Generation results", images.map { url ->
                Node(url, className = "Image") { selected = url; true }
            }, collectionInfo = Node.Grid(images.size, 1)),
            Node("Generate", bounds = Rect(650, 1500, 950, 1650)) {
                attempts++
                if (accept) accepted++
                accept
            }
        )
        service.rootInActiveWindow = Node("SeaArt /create/image", controls + Node(marker))
        advances++
        flow.advance()
    }
    suspend fun scan(expected: String) {
        scans++
        val result = SeaArtDownloadImporter.scan(service)
        check(result.status == expected) { "scan=$scans $result expected=$expected" }
    }
    fun file(name: String, payload: String, at: Long) {
        val f = File(dir, "source-${service.contentResolver.rows.size}")
        f.writeText(payload)
        service.contentResolver.add(f, name, at)
    }
    val old = "https://seaart.ai/archive/oldimage.png"
    var grid = listOf(old)
    repeat(10) { cycle ->
        val wall = System.nanoTime()
        val simulated = Clock.now
        val id = begin()
        val before = attempts
        screen(grid, "Continue with Google")
        repeat(3) { screen(grid); expect("awaiting_user_login") }
        screen(grid, "My profile")
        expect("awaiting_generate")
        check(attempts == before)
        repeat(3) { round ->
            screen(grid)
            expect("awaiting_download")
            check(accepted == cycle * 3 + round + 1)
            screen(grid, "Generating")
            repeat(random.nextInt(2, 6)) { screen(grid); expect("awaiting_download") }
            val fresh = List(4) { "https://seaart.ai/demo/image_${cycle}_${round}_$it.png" }
            screen(fresh) // old rows scrolled away
            expect("awaiting_download")
            screen(grid + "https://seaart.ai/other/oldimage.png")
            expect("awaiting_download")
            grid = grid + fresh
            fresh.forEachIndexed { index, url ->
                screen(grid)
                expect("awaiting_download_detail")
                check(selected == url)
                screen(grid, detail = true)
                expect("download_requested")
                check(url in downloads)
                val name = url.substringAfterLast('/')
                file(name, "obsolete-data", Clock.now - 1000)
                scan("not_found")
                screen(grid, detail = true)
                Clock.now += random.nextLong(1000, 5000)
                file(name, url, Clock.now)
                scan(if (index == 3) "imported" else "image_saved")
                saves++
                scan("not_pending")
                val paths = store.list().getJSONObject(cycle).getJSONArray("image_paths")
                check(paths.length() == round * 4 + index + 1)
                check(File(paths.getString(paths.length() - 1)).readText() == url)
                check(File(dir, prefs.get("seaartPostCopyName")).readText() == url)
                val completed = round + if (index == 3) 1 else 0
                check(prefs.get("seaartRepeatCompleted") == completed.toString())
                check(prefs.get("seaartXHandoffReady") == if (completed == 3) id else "")
                expect(when {
                    index < 3 -> "awaiting_download"
                    completed < 3 -> "awaiting_generate"
                    else -> "x_post_review_pending"
                })
            }
        }
        maxNs = maxOf(maxNs, System.nanoTime() - wall)
        maxSim = maxOf(maxSim, Clock.now - simulated)
        grid = grid.takeLast(4) + old
    }
    check(saves == 120 && downloads.size == saves && attempts == 30)
    println("normal=10 sets=30 saved=$saves downloads=${downloads.size} maxNormalNs=$maxNs maxNormalSimMs=$maxSim")

    begin()
    accept = false
    repeat(5) { screen(grid); expect("generation_submission_unknown") }
    check(attempts == 31)
    accept = true
    begin()
    screen(grid)
    Clock.now += 900001
    repeat(5) { screen(grid); expect("generation_result_unknown") }
    check(attempts == 32)
    begin()
    screen(grid)
    prefs.put("seaartPendingState", "") // simulated user stop
    repeat(5) { screen(grid); expect(""); scan("not_pending") }
    check(attempts == 33)
    begin()
    screen(grid)
    screen(grid, "Generating")
    val last = grid + List(4) { "https://seaart.ai/demo/conflict_$it.png" }
    screen(last)
    screen(last, detail = true)
    val name = selected.substringAfterLast('/')
    repeat(2) { file(name, "conflicting-$it", Clock.now + 1) }
    repeat(3) { scan("ambiguous"); expect("download_requested") }
    check(attempts == 34 && downloads.size == 121)

    // #249 diagnostic. A future fix may safely leave this candidate pending.
    begin()
    screen(grid)
    val early = "https://seaart.ai/archive/earlyold.png"
    val stale = grid + early + List(3) { "https://seaart.ai/archive/earlyold_$it.png" }
    screen(stale)
    expect("awaiting_download")
    screen(stale, "Generating")
    screen(stale)
    val wrong = state() == "awaiting_download_detail" && selected == early
    check(wrong || state() in setOf("awaiting_download", "generation_result_unknown"))
    check(attempts == 35 && accepted == 34)
    check(dir.walk().count { it.extension == "img" } == saves)
    check(dir.listFiles()!!.count { it.name.startsWith("post_") } == saves)
    markTime()
    println("maxCycleNs=$peakNs maxCycleSimMs=$peakSim")
    val bytes = dir.walk().filter { it.isFile }.sumOf { it.length() }
    println("knownEarlySelection=$wrong advances=$advances scans=$scans attempts=$attempts accepted=$accepted " +
        "downloads=${downloads.size} saves=$saves bytes=$bytes simulatedMs=${Clock.now-start} elapsedNs=${System.nanoTime()-real}")
}
