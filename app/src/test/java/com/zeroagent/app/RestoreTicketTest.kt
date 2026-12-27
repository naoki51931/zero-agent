package com.zeroagent.app

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption.READ
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun openTicket(dir: Path) = RestoreTicket.open(dir) {
    FileChannel.open(dir, READ).use { it.force(true) }
}

// Separate JVM, private temporary files only. The preference write here is a
// stand-in for commit; no Android classes or real settings are involved.
internal object TicketWorker {
    @JvmStatic fun main(args: Array<String>) {
        val dir = Paths.get(args[0])
        val mode = args[1]
        openTicket(dir).use { ticket ->
            check(ticket.clearAtStartup())
            if (mode == "cancel") return
            val ok = ticket.commit {
                if (mode == "before") Runtime.getRuntime().halt(31)
                if (mode == "false") return@commit false
                Files.write(dir.resolve("simulated"), byteArrayOf(1))
                if (mode == "after") Runtime.getRuntime().halt(32)
                true
            }
            check(ok == (mode == "success"))
        }
    }
}

class RestoreTicketTest {
    @get:Rule val temp = TemporaryFolder()

    private fun child(dir: Path, mode: String): Int {
        val cp = listOf(TicketWorker::class.java, RestoreTicket::class.java, Unit::class.java)
            .map { File(it.protectionDomain.codeSource.location.toURI()).path }
            .distinct().joinToString(File.pathSeparator)
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-cp", cp,
            TicketWorker::class.java.name, dir.toString(), mode
        ).start()
        try {
            check(process.waitFor(20, TimeUnit.SECONDS))
            return process.exitValue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    @Test fun restartBeforeAndAfterSimulatedSettingsWrite() {
        for ((mode, exit) in mapOf("before" to 31, "after" to 32, "false" to 0, "success" to 0, "cancel" to 0)) {
            val dir = temp.newFolder().toPath()
            assertEquals(mode, exit, child(dir, mode))
            assertEquals(mode in setOf("after", "success"), Files.exists(dir.resolve("simulated")))
            openTicket(dir).use {
                assertEquals(mode, mode in setOf("success", "cancel"), it.clearAtStartup())
            }
        }
    }

    @Test fun failedDirectorySyncNeverReachesSettings() {
        val dir = temp.newFolder().toPath()
        var writes = 0
        RestoreTicket.open(dir) { throw IOException() }.use { ticket ->
            assertThrows(IOException::class.java) { ticket.commit { writes++; true } }
        }
        assertEquals(0, writes)
        openTicket(dir).use { assertFalse(it.clearAtStartup()) }
    }

    @Test fun malformedOrExistingTicketCannotBeReplaced() {
        for (contents in listOf(byteArrayOf(), byteArrayOf(1), ByteArray(36))) {
            val dir = temp.newFolder().toPath()
            val file = Files.write(dir.resolve("restore-pending-v1"), contents)
            openTicket(dir).use { ticket ->
                assertFalse(ticket.clearAtStartup())
                assertThrows(IOException::class.java) { ticket.commit { fail(); true } }
                assertArrayEquals(contents, Files.readAllBytes(file))
            }
        }
    }

    @Test fun settingsSuccessAloneCannotClearAnotherTicket() {
        val dir = temp.newFolder().toPath()
        val file = dir.resolve("restore-pending-v1")
        val replacement = ByteArray(36) { 65 }
        val gate = RestoreGate()
        openTicket(dir).use { ticket ->
            assertThrows(RestoreUnknown::class.java) {
                gate.commit(0) {
                    ticket.commit {
                        Files.write(file, replacement)
                        true
                    }
                }
            }
            assertTrue(gate.unknown)
            assertArrayEquals(replacement, Files.readAllBytes(file))
        }
        openTicket(dir).use { assertFalse(it.clearAtStartup()) }
    }

    @Test fun staleRevisionRejectedBeforeReservation() {
        val dir = temp.newFolder().toPath()
        openTicket(dir).use { ticket ->
            val gate = RestoreGate(initialRevision = 41)
            assertThrows(IllegalStateException::class.java) {
                gate.commit(0) { ticket.commit { true } }
            }
            assertTrue(ticket.clearAtStartup())
            gate.commit(41) { ticket.commit { true } }
            assertFalse(gate.unknown)
        }
    }

    @Test fun copyAndRestoreHoldsAreIndependentAcrossReopen() {
        val dir = temp.newFolder().toPath()
        openTicket(dir).use { owner ->
            owner.copyFinalization().begin()
            assertTrue(owner.commit { true })
        }
        openTicket(dir).use { owner ->
            assertTrue(owner.clearAtStartup())
            assertFalse(owner.copyFinalization().clearAtStartup())
            assertThrows(IOException::class.java) { owner.copyFinalization().begin() }
        }
    }

    @Test fun staleCopyCompletionCannotReleaseTheNextImage() {
        openTicket(temp.newFolder().toPath()).use { owner ->
            val copies = owner.copyFinalization()
            val first = copies.begin()
            first()
            val second = copies.begin()
            assertThrows(IllegalStateException::class.java) { first() }
            assertFalse(copies.clearAtStartup())
            second()
            repeat(6) { copies.begin().invoke() }
            assertTrue(copies.clearAtStartup())
        }
    }

    @Test fun interruptedCopyDoesNotReleaseRestoreOrPermitASecondCopy() {
        openTicket(temp.newFolder().toPath()).use { owner ->
            val copies = owner.copyFinalization()
            assertFalse(owner.commit { false })
            assertFalse(copies.commit { false })
            assertFalse(copies.clearAtStartup())
            assertFalse(owner.clearAtStartup())
        }
    }
}
