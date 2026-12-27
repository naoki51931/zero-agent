package com.zeroagent.app

import java.io.Closeable
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID

/**
 * One owner for the lifetime of the app process. The lock is independent of
 * the pending file: process death releases ownership but leaves evidence.
 * All restores in that process are serialized by LocalSettings.
 */
internal class RestoreTicket private constructor(
    private val owner: FileLock,
    private val pending: Path,
    private val syncDirectory: () -> Unit
) : Closeable {
    companion object {
        fun open(directory: Path, syncDirectory: () -> Unit): RestoreTicket {
            val channel = FileChannel.open(directory.resolve("restore-owner-v1"), CREATE, WRITE, NOFOLLOW_LINKS)
            try {
                val lock = checkNotNull(channel.tryLock())
                return RestoreTicket(lock, directory.resolve("restore-pending-v1"), syncDirectory)
            } catch (failure: Exception) {
                channel.close()
                throw failure
            }
        }
    }

    // Same process owner, independent pending file. A failed copy finalization
    // must block SeaArt even if commit already changed the in-memory preferences.
    fun copyFinalization() = RestoreTicket(owner, pending.resolveSibling("seaart-copy-pending-v1"), syncDirectory)

    // No parsing or repair on startup. Even a zero-length or malformed ticket blocks.
    fun clearAtStartup(): Boolean = owner.isValid && Files.notExists(pending, NOFOLLOW_LINKS)

    private val selected = pending.resolveSibling("settings-generation-v1")
    private val staging = pending.resolveSibling("settings-generation-next-v1")

    // This file contains only an opaque generation, never preferences or key material.
    fun generation(): String? {
        check(owner.isValid && Files.notExists(staging, NOFOLLOW_LINKS))
        if (Files.notExists(selected, NOFOLLOW_LINKS)) return null
        val bytes = ByteArray(36)
        Files.newInputStream(selected, NOFOLLOW_LINKS).buffered().use { input ->
            for (index in bytes.indices) bytes[index] = input.read().also { check(it >= 0) }.toByte()
            check(input.read() == -1)
        }
        return String(bytes, Charsets.US_ASCII).also { check(UUID.fromString(it).toString() == it) }
    }

    /** Publish only after the encrypted snapshot commits. Keep the pending ticket
     * through directory sync and readback, including on the first cutover. */
    fun publish(previous: String?, write: (String) -> Boolean): String {
        val next = UUID.randomUUID().toString()
        check(commit {
            check(generation() == previous)
            if (!write(next)) return@commit false
            check(generation() == previous)
            FileChannel.open(staging, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
                Channels.newOutputStream(channel).write(next.toByteArray(Charsets.US_ASCII))
                channel.force(true)
            }
            Files.move(staging, selected, ATOMIC_MOVE)
            syncDirectory()
            generation() == next
        })
        return next
    }

    private fun verify(token: ByteArray) {
        check(owner.isValid)
        Files.newInputStream(pending, NOFOLLOW_LINKS).buffered().use { input ->
            for (byte in token) check(input.read() == byte.toInt())
            check(input.read() == -1)
        }
    }

    fun commit(writeSettings: () -> Boolean): Boolean {
        val release = begin()
        if (!writeSettings()) return false
        release()
        return true
    }

    // The release capability exists only in the process that created the ticket.
    fun begin(): () -> Unit {
        check(owner.isValid)
        val token = UUID.randomUUID().toString().toByteArray(Charsets.US_ASCII)
        // The final name itself is the reservation. No replace, rename or cleanup on failure.
        FileChannel.open(pending, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
            val out = Channels.newOutputStream(channel)
            out.write(token)
            out.flush()
            channel.force(true)
        }
        syncDirectory()
        verify(token)
        return {
            verify(token)
            // An unpersisted unlink can leave a conservative hold on reboot.
            Files.delete(pending)
        }
    }

    override fun close() = owner.channel().close()
}
