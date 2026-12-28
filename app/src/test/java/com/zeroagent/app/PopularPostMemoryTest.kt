package com.zeroagent.app

import com.zeroagent.app.PopularPostMemory.Post
import com.zeroagent.app.PopularPostMemory.Reason
import com.zeroagent.app.PopularPostMemory.Unavailable
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PopularPostMemoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = folder.root.resolve("posts.json")
    private val alias = "https://www.twitter.com/Mock/status/11111/?s=20"
    private val canonical = "https://x.com/mock/status/11111"
    private val row = """{"id":"11111","author":"Mock","url":"$alias","text":"本文","likes":1,"collectedAt":10}"""
    private fun post(id: Int) = Post("$id", "https://x.com/mock/status/$id", "mock", "本文", 1, 10)
    private fun record(likes: Long = 1) =
        XPostRecordEvidence.Record(requireNotNull(XPostRecordEvidence.status(canonical)), "本文", likes)

    private class TestStorage : PopularPostMemory.Storage() {
        var fault = ""
        var writes = 0
        val temps = mutableSetOf<File>()
        override fun load(file: File): ByteArray? {
            if (fault == "read") throw IOException()
            return super.load(file)
        }
        override fun write(temp: File, bytes: ByteArray) {
            assertTrue(temps.add(temp))
            if (fault == "partial") {
                temp.writeBytes(bytes.copyOf(5))
                throw IOException()
            }
            super.write(temp, bytes)
        }
        override fun replace(temp: File, file: File) {
            assertEquals(file.parentFile, temp.parentFile)
            if (fault == "move") throw AtomicMoveNotSupportedException("", "", "")
            super.replace(temp, file)
            writes++
        }
    }

    private val storage = TestStorage()
    private val memory get() = PopularPostMemory(file, storage)
    private fun held(reason: Reason, action: () -> Unit) {
        val before = file.readBytes()
        assertEquals(reason, assertThrows(Unavailable::class.java) { action() }.reason)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun aliasDuplicateDoesNotRefreshAndLikesUpdateOnce() {
        file.writeText("[$row]")
        val before = file.readBytes()
        assertEquals(canonical, memory.popular().single().url)
        assertEquals(PopularPostMemory.VerifiedWrite(), memory.saveVerified(listOf(record(), record())))
        assertArrayEquals(before, file.readBytes())
        assertEquals(0, storage.writes)
        assertEquals(1, memory.saveVerified(listOf(record(7))).updated)
        assertEquals(7L, memory.popular().single().likes)
        assertTrue(file.readText().replace("\\/", "/").contains(alias))
        assertEquals(1, storage.writes)
    }

    @Test fun malformedFutureAndNonstandardDataNeverBecomeEmpty() {
        val invalid = listOf("", "[$row,", "[$row] trailing", """{"version":2}""", "[$row,null]",
            "[$row,]", "[/*comment*/$row]", row.replaceFirst("{", """{"future":true,""").let { "[$it]" },
            "[$row]".replaceFirst("{", """{"id":"11111","""),
            "[$row]".replace(":1,", ":\"1\","), "[$row]".replace(":1,", ":01,"),
            "[$row]".replace("本文", "\\ud800"), "[$row]".replace("本文", "\n"))
        for (raw in invalid) {
            file.writeText(raw)
            held(Reason.FORMAT) { memory.popular() }
            held(Reason.FORMAT) { memory.saveVerified(listOf(record())) }
            held(Reason.FORMAT) { memory.delete("11111") }
        }
        file.writeBytes(byteArrayOf(0xff.toByte()))
        held(Reason.FORMAT) { memory.save(post(22222)) }
        assertEquals(0, storage.writes)
    }

    @Test fun strictLinkRequiresAllThreeFields() {
        for (path in listOf("user@x.com/mock", "x.com:81/mock", "x.com/sub/mock",
            "x.com/%6dock", "x.com/other", "x.com.invalid/mock")) {
            val url = "https://$path/status/11111"
            assertNull(post(11111).copy(url = url).canonicalUrl())
            file.writeText("[${row.replace(alias, url)}]")
            held(Reason.FORMAT) { memory.popular() }
            held(Reason.FORMAT) { memory.save(post(22222)) }
        }
        assertNull(post(11111).copy(id = "22222").canonicalUrl())
    }

    @Test fun conflictsNeverChooseAWinner() {
        file.writeText("[$row,$row]")
        held(Reason.CONFLICT) { memory.popular() }
        held(Reason.CONFLICT) { memory.save(post(22222)) }
        file.writeText("[$row]")
        val another = post(11111).copy(author = "other", url = canonical.replace("mock", "other"))
        held(Reason.CONFLICT) { memory.saveAll(listOf(post(22222), another)) }
        held(Reason.CONFLICT) { memory.saveVerified(listOf(record(), record(2))) }
        assertEquals(0, storage.writes)
    }

    @Test fun readPartialAndAtomicMoveFailuresPreserveBytes() {
        file.writeText("[$row]")
        for (stage in listOf("read", "partial", "move")) {
            storage.fault = stage
            held(if (stage == "read") Reason.READ else Reason.WRITE) { memory.saveVerified(listOf(record(5))) }
            assertEquals(listOf(file), folder.root.listFiles()!!.toList())
        }
        assertEquals(0, storage.writes)
        assertEquals(2, storage.temps.size)
    }

    @Test fun fullStoreAllowsUpdatesButNeverEvicts() {
        assertEquals(500, memory.saveAll((11111..11610).map(::post)))
        held(Reason.LIMIT) { memory.save(post(22222)) }
        assertEquals(1, memory.saveVerified(listOf(record(6))).updated)
        assertEquals(500, memory.popular(limit = 500).size)
        assertEquals(6L, memory.popular().first().likes)
        file.writeText(List(501) { row.replace("11111", (11111 + it).toString()) }.joinToString(",", "[", "]"))
        held(Reason.LIMIT) { memory.save(post(22222)) }
    }

    @Test fun readLimitAlsoAppliesBeforeDeleteOrMerge() {
        file.writeText("[]".padEnd(PopularPostMemory.MAX_BYTES + 1))
        held(Reason.LIMIT) { memory.popular() }
        held(Reason.LIMIT) { memory.delete("11111") }
        held(Reason.LIMIT) { memory.saveAll(listOf(post(22222))) }
    }

    @Test fun simultaneousStoresRetainBothUpdates() {
        file.writeText("[$row]")
        val pool = Executors.newFixedThreadPool(2)
        val start = CyclicBarrier(2)
        try {
            val jobs = (22221..22222).map { id ->
                pool.submit<Boolean> {
                    val store = memory
                    start.await(10, TimeUnit.SECONDS)
                    store.save(post(id))
                }
            }
            jobs.forEach { assertTrue(it.get(15, TimeUnit.SECONDS)) }
            assertEquals(setOf("11111", "22221", "22222"), memory.popular().map { it.id }.toSet())
            assertEquals(2, storage.writes)
        } finally { pool.shutdownNow() }
    }

    @Test fun explicitDeleteAndClearRemainAvailable() {
        assertTrue(memory.popular().isEmpty())
        memory.saveAll(listOf(post(11111), post(22222).copy(text = "雪☃\n\"\\\\/😀")))
        memory.delete("11111")
        assertEquals("雪☃\n\"\\\\/😀", memory.popular().single().text)
        memory.clear()
        assertFalse(file.exists())
    }
}
