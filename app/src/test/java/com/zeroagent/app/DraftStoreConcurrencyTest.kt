package com.zeroagent.app

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftStoreConcurrencyTest {
    @get:Rule val temp = TemporaryFolder()
    private val time = 1700000000000L
    private fun store() = CharacterDraftStore(temp.root, { time }) { error("No content provider") }

    @Test(timeout = 15000) fun cancelledSaveAlreadyInStoreCanCommitWithoutNotifying() = runBlocking {
        val old = store()
        val id = old.add(JSONObject())
        val other = store()
        val copying = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = AtomicReference<Thread>()
        val notifications = mutableListOf<String>()
        // Hold the manifest after reading the row but before registering its image.
        val attachment = async(Dispatchers.IO) {
            other.attachImage(id) {
                copying.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                ByteArray(16).inputStream()
            }
        }
        try {
            assertTrue(copying.await(5, TimeUnit.SECONDS))
            val save = launch(start = CoroutineStart.UNDISPATCHED) {
                saveDraftSettings("model", "style", { model, lora ->
                    writer.set(Thread.currentThread())
                    old.updateGenerationSettings(id, model, lora)
                }) { notifications.add(it) }
            }
            // Cancellation suppresses the callback, not an in-flight blocking call.
            withTimeout(5000) {
                while (writer.get()?.state != Thread.State.BLOCKED) {
                    check(save.isActive) { "Settings write bypassed the attachment lock" }
                    delay(1)
                }
            }
            save.cancel()
            release.countDown()
            save.join()
            assertTrue(attachment.await())
            assertTrue(notifications.isEmpty())
            val row = store().list().getJSONObject(0)
            assertEquals("model", row.getString("seaart_model"))
            assertEquals("style", row.getString("seaart_lora"))
            assertEquals("ready_for_post_review", row.getString("status"))
            assertEquals(1, row.getJSONArray("image_paths").length())
        } finally {
            release.countDown()
        }
    }

    @Test fun distinctStoresKeepConcurrentAddsEditsAndImage() = runBlocking {
        val a = store().add(JSONObject())
        val b = store().add(JSONObject())
        val start = CompletableDeferred<Unit>()
        val writes = listOf<() -> Boolean>(
            { store().add(JSONObject()) !in setOf(a, b) },
            { store().updateGenerationSettings(a, "first", "") },
            { store().updateGenerationSettings(b, "second", "") },
            { store().attachImage(a) { ByteArray(16).inputStream() } }
        ).map { write -> async(Dispatchers.IO) { start.await(); write() } }
        start.complete(Unit)
        assertTrue(writes.awaitAll().all { it })
        val rows = store().list()
        assertEquals(3, rows.length())
        assertEquals("first", rows.getJSONObject(0).getString("seaart_model"))
        assertEquals("second", rows.getJSONObject(1).getString("seaart_model"))
        assertEquals(1, rows.getJSONObject(0).getJSONArray("image_paths").length())
    }

    @Test fun unreadableManifestIsNeverReplaced() {
        val first = store()
        val file = temp.root.resolve("character_drafts/drafts.json")
        for (text in listOf("[", "{}", "[{}]", "[] trailing")) {
            file.writeText(text)
            assertFalse(first.updateGenerationSettings("a", "model", ""))
            assertFalse(store().attachImage("a") { error("Unexpected read") })
            assertThrows(DraftManifest.Unavailable::class.java) { store().add(JSONObject()) }
            assertThrows(DraftManifest.Unavailable::class.java) { store().list() }
            assertEquals(text, file.readText())
        }
    }
}
