package com.zeroagent.app

import com.zeroagent.app.XImageAssociationGuard.Anchor
import com.zeroagent.app.XImageAssociationGuard.Box
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XLocalImageAssociationsTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { folder.newFile().apply { writeText("[]") } }
    private val uri = "content://com.zeroagent.app.test/screens/1"
    private val first = Anchor("10001", "a".repeat(64), Box(0, 0, 100, 100), Box(1, 2, 20, 30))
    private val second = Anchor("10002", "b".repeat(64), first.card, Box(40, 50, 60, 70))

    private class Store(val file: File) {
        fun save(uri: String, vararg anchors: Anchor) = XLocalImageAssociations.record(
            uri, anchors.toList(), { file.readText() }, { file.writeText(it) }
        )
        fun rows() = JSONArray(file.readText())
    }

    @Test fun reopenAndReplay() {
        assertEquals(2, Store(file).save(uri, first, second))
        val reopened = Store(file)
        assertEquals(0, reopened.save(uri, first, second))
        val rows = reopened.rows()
        assertEquals(2, rows.length())
        listOf(first, second).forEachIndexed { i, anchor ->
            val row = rows.getJSONObject(i)
            assertEquals(uri, row.getString("screenshotUri"))
            assertEquals(anchor.postId, row.getString("postId"))
            assertEquals(anchor.mediaHash, row.getString("mediaHash"))
            with(anchor.media) {
                assertEquals(listOf(left, top, right, bottom),
                    listOf("left", "top", "right", "bottom").map { row.getInt(it) })
            }
        }
    }

    @Test fun damagedHistoryIsUntouched() {
        Store(file).save(uri, first)
        val valid = file.readText()
        for (bad in listOf(valid.dropLast(1), valid + "junk", valid.dropLast(1) + ",{}]",
            valid.replaceFirst("10001", "99999"))) {
            file.writeText(bad)
            assertEquals(0, Store(file).save(uri + "2", second))
            assertEquals(bad, file.readText())
        }
    }

    @Test fun staleScreenshotCannotReassignRegionOrHash() {
        Store(file).save(uri, first)
        val before = file.readText()
        assertEquals(0, Store(file).save(uri, second.copy(media = first.media)))
        assertEquals(0, Store(file).save(uri, second.copy(mediaHash = first.mediaHash)))
        assertEquals(before, file.readText())
        assertEquals(1, Store(file).save(uri + "2", second.copy(media = first.media)))
    }

    @Test fun rejectAmbiguousOrIncompleteBatch() {
        val store = Store(file)
        assertEquals(0, store.save(uri, first, second.copy(mediaHash = first.mediaHash)))
        assertEquals(0, store.save(uri, first, second.copy(media = first.media)))
        assertEquals(0, store.save(uri, first.copy(postId = "")))
        assertEquals(0, store.save(uri, first.copy(mediaHash = "")))
        assertEquals(0, store.save(uri, first.copy(media = Box(1, 2, 101, 30))))
        assertEquals("[]", file.readText())
    }

    @Test fun keepNewest180AndLeaveReadFailuresUntouched() {
        val store = Store(file)
        store.save(uri, first)
        val template = file.readText().removeSurrounding("[", "]")
        file.writeText((1..180).joinToString(",", "[", "]") { template.replace(uri, "$uri/$it") })
        val before = file.readText()
        assertEquals(0, XLocalImageAssociations.record(uri, listOf(second),
            { error("unreadable") }, { file.writeText(it) }))
        assertEquals(before, file.readText())
        assertEquals(1, store.save(uri, second))
        val rows = Store(file).rows()
        assertEquals(180, rows.length())
        assertEquals("$uri/2", rows.getJSONObject(0).getString("screenshotUri"))
        assertEquals(uri, rows.getJSONObject(179).getString("screenshotUri"))
    }

    @Test fun concurrentWritersPreserveExistingRows() {
        Store(file).save(uri, first)
        val pool = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            val jobs = (2..17).map { i ->
                pool.submit<Int> { start.await(); Store(file).save("$uri/$i", second) }
            }
            start.countDown()
            jobs.forEach { assertEquals(1, it.get()) }
            val rows = Store(file).rows()
            assertEquals(17, rows.length())
            assertEquals(setOf(uri) + (2..17).map { "$uri/$it" },
                (0 until rows.length()).map { rows.getJSONObject(it).getString("screenshotUri") }.toSet())
        } finally {
            pool.shutdownNow()
        }
    }
}
