package com.zeroagent.app

import java.io.File
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftManifestTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun malformedManifestIsNeverReplacedWithAnEmptyDraftList() {
        val path = folder.newFile()
        val corrupt = "[{\"id\":\"keep-existing\"}"
        path.writeText(corrupt)
        val store = DraftManifest(path)
        assertThrows(DraftManifest.Unavailable::class.java) { store.read() }
        assertThrows(DraftManifest.Unavailable::class.java) { store.locked { store.write(it) } }
        assertEquals(corrupt, path.readText())
    }

    @Test fun absentManifestCanBeCreatedAndConcurrentInstancesPreserveUpdates() {
        val path = File(folder.root, "drafts.json")
        assertEquals(0, DraftManifest(path).read().length())
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val workers = (1..8).map { id ->
            thread {
                runCatching {
                    val storage = DraftManifest(path)
                    storage.locked { storage.write(it.put(JSONObject().put("id", id))) }
                }.exceptionOrNull()?.let { failures.add(it) }
            }
        }
        workers.forEach { it.join() }
        assertTrue(failures.toString(), failures.isEmpty())
        val rows = DraftManifest(path).read()
        assertEquals((1..8).toSet(), (0 until rows.length()).map { rows.getJSONObject(it).getInt("id") }.toSet())
        assertEquals(listOf("drafts.json"), folder.root.list()?.sorted())
    }
}
