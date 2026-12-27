package com.zeroagent.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

class PopularPostMemory internal constructor(private val file: File, private val io: Storage = Storage()) {
    constructor(context: Context) : this(File(context.filesDir, "popular_x_posts.json"))

    companion object {
        // Covers the complete read/merge/replace, including other instances in this process.
        private val lock = Any()
        internal const val MAX_POSTS = 500
        internal const val MAX_BYTES = 8 * 1024 * 1024
    }

    enum class Reason { READ, FORMAT, LIMIT, CONFLICT, WRITE }
    class Unavailable(val reason: Reason) : IOException("投稿記録を保留しました（$reason）")

    data class Post(
        val id: String,
        val url: String,
        val author: String,
        val text: String,
        val likes: Long,
        val collectedAt: Long = System.currentTimeMillis()
    ) {
        fun canonicalUrl(): String? {
            if (url.length > 6000 || !author.matches(Regex("[a-zA-Z0-9_]{1,15}"))) return null
            val status = XPostRecordEvidence.status(url) ?: return null
            return status.url.takeIf { status.id == id && status.author == author.lowercase() }
        }

        internal fun validate() {
            if (text.length > 2000 || likes < 0 || collectedAt < 0 || canonicalUrl() == null)
                throw Unavailable(Reason.FORMAT)
        }
    }

    data class VerifiedWrite(val added: Int = 0, val updated: Int = 0)

    internal fun saveVerified(records: List<XPostRecordEvidence.Record>): VerifiedWrite {
        val now = System.currentTimeMillis()
        return merge(records.map { Post(it.status.id, it.status.url, it.status.author, it.content, it.likes, now) })
    }

    fun save(post: Post): Boolean {
        merge(listOf(post))
        return true
    }

    fun saveAll(posts: List<Post>): Int = merge(posts).let { it.added + it.updated }

    private fun merge(posts: List<Post>): VerifiedWrite = synchronized(lock) {
        val existing = read().associateBy { it.id }.toMutableMap()
        var added = 0
        var updated = 0
        val seen = mutableSetOf<String>()
        for (post in posts) {
            post.validate()
            val old = existing[post.id]
            val first = seen.add(post.id)
            if (old != null) {
                if (old.canonicalUrl() != post.canonicalUrl()) throw Unavailable(Reason.CONFLICT)
                if (old.text == post.text && old.likes == post.likes) continue
                if (!first) throw Unavailable(Reason.CONFLICT)
                updated++
            } else {
                if (existing.size >= MAX_POSTS) throw Unavailable(Reason.LIMIT)
                added++
            }
            existing[post.id] = old?.copy(text = post.text, likes = post.likes, collectedAt = post.collectedAt) ?: post
        }
        if (added + updated > 0) persist(existing.values.toList())
        VerifiedWrite(added, updated)
    }

    fun popular(minLikes: Long = 0, limit: Int = 50): List<Post> = synchronized(lock) {
        read().filter { it.likes >= minLikes }
            .sortedWith(compareByDescending<Post> { it.likes }.thenByDescending { it.collectedAt })
            .take(limit.coerceIn(0, MAX_POSTS))
            .map { it.copy(url = it.canonicalUrl()!!) }
    }

    fun delete(id: String) = synchronized(lock) {
        val rows = read()
        if (rows.any { it.id == id }) persist(rows.filterNot { it.id == id })
    }

    // Explicit clear only. Never used for recovery.
    fun clear() {
        synchronized(lock) { guarded(Reason.WRITE) { Files.deleteIfExists(file.toPath()) } }
    }

    private inline fun <T> guarded(reason: Reason, block: () -> T): T = try {
        block()
    } catch (e: Unavailable) {
        throw e
    } catch (_: Exception) {
        throw Unavailable(reason)
    }

    private fun read(): List<Post> {
        val bytes = guarded(Reason.READ) { io.load(file) } ?: return emptyList()
        return guarded(Reason.FORMAT) { PostArrayReader(bytes.decodeToString(throwOnInvalidSequence = true)).rows() }
    }

    private fun persist(posts: List<Post>) = guarded(Reason.WRITE) {
        val arr = JSONArray()
        posts.forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("url", p.url).put("author", p.author)
                .put("text", p.text).put("likes", p.likes).put("collectedAt", p.collectedAt))
        }
        val bytes = arr.toString().encodeToByteArray(throwOnInvalidSequence = true)
        if (bytes.size > MAX_BYTES) throw Unavailable(Reason.LIMIT)
        val temp = File.createTempFile(file.name, ".tmp", file.absoluteFile.parentFile)
        try {
            io.write(temp, bytes)
            io.replace(temp, file)
        } finally {
            runCatching { temp.delete() }
        }
    }

    internal open class Storage {
        open fun load(file: File): ByteArray? {
            val path = file.toPath()
            // An inconclusive existence check must never become an empty store.
            if (Files.notExists(path, NOFOLLOW_LINKS)) return null
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw Unavailable(Reason.READ)
            return Files.newInputStream(path).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - output.size()))
                    if (count < 0) break
                    if (output.size() + count > MAX_BYTES) throw Unavailable(Reason.LIMIT)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }

        open fun write(temp: File, bytes: ByteArray) = temp.writeBytes(bytes)
        open fun replace(temp: File, file: File) {
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
    }
}
