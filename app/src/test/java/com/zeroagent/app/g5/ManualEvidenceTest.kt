package com.zeroagent.app.g5

import org.junit.Test

// Local consent only. No automatic receipt, URL, generation or download capability.
private data class Confirmation(val run: Run, val picker: Long, val files: List<FileImage>)
private class Manual {
    val disk = Disk()
    var active = Run("draft", 7)
    var picker = 1L
    private val launchedFor = active to picker
    val local = mutableMapOf<String, FileImage>()
    val old = mutableSetOf<String>()
    val selected = mutableListOf<FileImage>()
    val saved = mutableListOf<Copy>()
    var phase = Phase.WAITING
    var receipt: Confirmation? = null
    var reserved: FileImage? = null

    fun interrupt(): Boolean {
        phase = Phase.HELD
        return false
    }

    private fun readable(f: FileImage) = disk.permission && f.document.isNotBlank() &&
        f.name.isNotBlank() && f.bytes.isNotEmpty() && f.document !in old && local[f.document] == f

    private fun valid(c: Confirmation) = c.run == active && c.picker == picker &&
        c.files == selected && selected.size == 4 && selected.all(::readable) &&
        selected.map { it.document }.distinct().size == 4 &&
        selected.map { it.name.lowercase() }.distinct().size == 4 &&
        selected.map { it.bytes }.distinct().size == 4

    // The picker returns explicit IDs. Never discover a substitute by scanning the folder.
    fun choose(ids: List<String>): Confirmation? {
        if (phase != Phase.WAITING || selected.isNotEmpty()) return null
        selected.addAll(ids.mapNotNull(local::get))
        val c = Confirmation(active, picker, selected.toList())
        if (launchedFor != (active to picker) || ids.size != 4 || !valid(c)) {
            interrupt()
            return null
        }
        return c
    }

    fun confirm(c: Confirmation?, approved: Boolean): Boolean {
        if (phase != Phase.WAITING) return false
        if (!approved || c == null || !valid(c)) return interrupt()
        receipt = c.copy(files = c.files.toList())
        phase = Phase.COPYING
        return true
    }

    fun reserve(): FileImage? {
        if (phase != Phase.COPYING || reserved != null) return null
        if (!valid(checkNotNull(receipt))) {
            interrupt()
            return null
        }
        return selected[saved.size].also { reserved = it }
    }

    fun copied(destination: String?): Boolean {
        if (phase != Phase.COPYING) return false
        val f = reserved ?: return interrupt()
        if (!valid(checkNotNull(receipt)) || destination.isNullOrBlank() || destination in local)
            return interrupt()
        val expected = Copy(active, f.document, destination, f.bytes)
        if (disk.files[destination] != expected || !disk.used.add(destination)) return interrupt()
        saved.add(expected)
        reserved = null
        if (saved.size == 4) {
            if (!disk.verify(saved)) return interrupt()
            old.addAll(selected.map { it.document })
            phase = Phase.MANUAL_REVIEW
        }
        return true
    }
}

private class Selection {
    val m = Manual()
    val files = List(4) { FileImage("doc-$it", "file-$it.png", "payload-$it") }
    val ids = files.map { it.document }
    init { files.associateByTo(m.local) { it.document } }
    fun begin() = check(m.confirm(m.choose(ids), true))
    fun write(f: FileImage, path: String = "private-${f.document}"): String {
        m.disk.files[path] = Copy(m.active, f.document, path, f.bytes)
        return path
    }
    fun save() = check(m.copied(write(checkNotNull(m.reserve()))))
    fun held(n: Int) {
        check(m.phase == Phase.HELD && m.saved.size == n)
        repeat(3) {
            check(m.choose(ids) == null && !m.confirm(m.receipt, true))
            check(m.reserve() == null && !m.copied("late"))
        }
    }
}

class ManualEvidenceTest {
    @Test fun onlyFourConfirmedFilesPrepareManualReview() = with(Selection()) {
        m.local["ignored"] = files.first().copy(document = "ignored")
        begin()
        repeat(4) {
            check(m.phase == Phase.COPYING)
            save()
        }
        check(m.saved.map { it.item } == ids && m.phase == Phase.MANUAL_REVIEW)
        check(m.reserve() == null && m.receipt?.run == m.active)
    }

    @Test fun refuseAmbiguousSelections() {
        for (event in listOf("three","five","duplicate","alias","same name","known old","missing",
            "empty","permission")) with(Selection()) {
            val last = files.last()
            val extra = FileImage("extra","extra.png","extra")
            m.local[extra.document] = extra
            when (event) {
                "alias" -> m.local[last.document] = last.copy(bytes = files.first().bytes)
                "same name" -> m.local[last.document] = last.copy(name = files.first().name.uppercase())
                "known old" -> m.old.add(last.document)
                "missing" -> m.local.remove(last.document)
                "empty" -> m.local[last.document] = last.copy(bytes = "")
                "permission" -> m.disk.permission = false
            }
            val picks = when (event) {
                "three" -> ids.take(3)
                "five" -> ids + extra.document
                "duplicate" -> ids.take(3) + ids.first()
                else -> ids
            }
            check(m.choose(picks) == null) { event }
            held(0)
        }
    }

    @Test fun latePickerResultCannotMoveToAnotherRequest() {
        for (newRun in listOf(false, true)) with(Selection()) {
            if (newRun) m.active = Run("draft", 9) else m.picker++
            check(m.choose(ids) == null)
            held(0)
        }
    }

    @Test fun requireCurrentExplicitConsent() {
        for (event in listOf("decline","missing ticket","wrong draft","old picker","changed list",
            "later run","permission","reread")) with(Selection()) {
            val c = checkNotNull(m.choose(ids))
            val presented = when (event) {
                "missing ticket" -> null
                "wrong draft" -> c.copy(run = Run("other", 7))
                "old picker" -> c.copy(picker = 0)
                "changed list" -> c.copy(files = files.reversed())
                else -> c
            }
            when (event) {
                "later run" -> m.active = Run("draft", 9)
                "permission" -> m.disk.permission = false
                "reread" -> m.local[ids.first()] = files.first().copy(bytes = "changed")
            }
            check(!m.confirm(presented, event != "decline")) { event }
            held(0)
        }
    }

    @Test fun holdUncertainCopiesWithoutReplacement() {
        for (event in listOf("interrupted","missing","permission","changed","job","picker","unknown",
            "short","wrong item","reuse","source destination")) with(Selection()) {
            begin()
            repeat(2) { save() }
            val f = checkNotNull(m.reserve())
            val path = write(f)
            when (event) {
                "interrupted" -> m.interrupt()
                "missing" -> m.local.remove(f.document)
                "permission" -> m.disk.permission = false
                "changed" -> m.local[ids.first()] = files.first().copy(bytes = "changed")
                "job" -> m.active = Run("draft", 8)
                "picker" -> m.picker++
                "short" -> write(f.copy(bytes = "short"))
                "wrong item" -> write(files.last(), path)
                "reuse" -> m.disk.used.add(path)
            }
            val reported = when (event) {
                "unknown" -> null
                "source destination" -> write(f, f.document)
                else -> path
            }
            check(!m.copied(reported)) { event }
            held(2)
            check(m.reserved == f && m.receipt != null)
        }
    }

    @Test fun rereadAllDestinationsAtCompletion() = with(Selection()) {
        begin()
        repeat(3) { save() }
        m.disk.files.remove(m.saved.first().destination)
        check(!m.copied(write(checkNotNull(m.reserve()))))
        held(4)
    }
}
