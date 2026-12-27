package com.zeroagent.app

import android.content.SharedPreferences
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.READ
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoresTest {
    @get:Rule val temp = TemporaryFolder()

    // An editor changes memory first. A subsequent commit flushes the whole file.
    private class FakeFile {
        val memory = mutableMapOf<String, String>()
        var disk = emptyMap<String, String>()
        var failure = ""

        private fun edit(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, String>()
            val type = SharedPreferences.Editor::class.java
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
                when (method.name) {
                    "putString" -> {
                        changes[args[0] as String] = args[1] as String
                        proxy
                    }
                    "commit" -> {
                        memory.putAll(changes)
                        if (failure == "throw") throw IllegalStateException()
                        if (failure == "false") false else {
                            disk = memory.toMap()
                            true
                        }
                    }
                    else -> error("Unexpected editor call")
                }
            } as SharedPreferences.Editor
        }

        fun open(): SharedPreferences {
            val type = SharedPreferences::class.java
            return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                when (method.name) {
                    "edit" -> edit()
                    "getString" -> memory[args[0]] ?: args[1]
                    "getAll" -> memory.toMap()
                    "contains" -> memory.containsKey(args[0])
                    else -> error("Unexpected store call")
                }
            } as SharedPreferences
        }
    }

    private val original = mapOf(
        "objective" to "original", "apiKey" to "synthetic", "planFollowupDraft" to "",
        "seaartPendingState" to "generation_submission_unknown", "seaartImagesInRound" to "3",
        "seaartImportReservation" to "prior"
    )
    private val legacy = FakeFile().apply { memory.putAll(original); disk = original }
    private val isolated = FakeFile()
    private fun file(name: String) = if (name == "zero_agent_settings") legacy else isolated

    private fun session(block: (SettingsStores) -> Unit) {
        val dir = temp.root.toPath()
        RestoreTicket.open(dir) { FileChannel.open(dir, READ).use { it.force(true) } }.use { ticket ->
            val stores = SettingsStores(ticket, { file(it).open() }, { file(it).memory.isNotEmpty() })
            block(stores)
        }
    }

    @Test fun stopDoesNotFlushUncertainValues() = failedWrite("false", "seaartActionLog")
    @Test fun reservationDoesNotFlushUncertainValues() = failedWrite("throw", "seaartRequestedAssetIds")

    private fun failedWrite(failure: String, record: String) {
        isolated.failure = failure
        session { stores ->
            assertTrue(stores.load())
            assertThrows(IllegalStateException::class.java) {
                stores.publish(BackupV1.names.associateWith { "unconfirmed" })
            }
            assertTrue(isolated.memory["objective"] == "unconfirmed")
            assertTrue(stores.edit(mapOf(record to "saved")).commit())
            assertTrue(legacy.disk == original + (record to "saved"))
            assertTrue(isolated.disk.isEmpty())
        }
        isolated.memory.clear()
        session { assertFalse(it.load()) }
    }

    @Test fun partialRestoreAndEditsStayIsolated() {
        session {
            assertTrue(it.load())
            assertTrue(isolated.memory.isEmpty())
            it.publish(mapOf("apiKey" to ""))
            assertTrue(it.edit(mapOf("lastPlan" to "body")).commit())
            it.publish(mapOf("objective" to "updated"))
            assertThrows(IllegalArgumentException::class.java) {
                it.edit(mapOf("apiKey" to "", "seaartPendingState" to ""))
            }
        }
        session {
            assertTrue(it.load())
            assertTrue(it.values() == mapOf("objective" to "updated", "apiKey" to "",
                "planFollowupDraft" to "", "lastPlan" to "body"))
            assertTrue(legacy.disk == original)
        }
    }

    @Test fun legacyEditOrMissingFieldDoesNotSelectAStaleCopy() {
        session { assertTrue(it.load()); it.publish(mapOf("objective" to "updated")) }
        legacy.memory["objective"] = "old-app-edit"
        session { assertFalse(it.load()) }
        legacy.memory.putAll(original)
        isolated.memory["objective"] = "different"
        session { assertFalse(it.load()) }
        isolated.memory["objective"] = "updated"
        isolated.memory.remove("apiKey")
        session { assertFalse(it.load()) }
    }

    @Test fun orphanAndForeignRecordsBlockSelection() {
        isolated.memory["seaartImportReservation"] = "foreign"
        session { assertFalse(it.load()) }
        isolated.memory.clear()
        session { assertTrue(it.load()); it.publish(mapOf("objective" to "updated")) }
        isolated.memory["seaartPendingState"] = "foreign"
        session { assertFalse(it.load()) }
        assertTrue(legacy.disk == original)
    }

    @Test fun failureAfterGenerationSwitchLeavesPendingTicket() {
        var syncs = 0
        val dir = temp.root.toPath()
        RestoreTicket.open(dir) { if (++syncs == 2) throw IOException() }.use { ticket ->
            val stores = SettingsStores(ticket, { file(it).open() }, { file(it).memory.isNotEmpty() })
            assertTrue(stores.load())
            assertThrows(IOException::class.java) { stores.publish(mapOf("objective" to "updated")) }
        }
        assertTrue(Files.exists(dir.resolve("restore-pending-v1")))
        session { assertFalse(it.load()) }
    }
}
