package com.zeroagent.app

import com.zeroagent.app.PopularPostMemory.Post
import com.zeroagent.app.PopularPostMemory.Reason
import com.zeroagent.app.PopularPostMemory.Unavailable
import org.json.JSONTokener

// org.json alone accepts extensions (comments, trailing data, coercions) that
// cannot be safely round-tripped. Consume only the flat, six-field schema.
internal class PostArrayReader(private val source: String) {
    private var pos = 0

    fun rows(): List<Post> {
        val posts = mutableListOf<Post>()
        val ids = mutableSetOf<String>()
        require(take('['))
        if (!take(']')) {
            do {
                if (posts.size == PopularPostMemory.MAX_POSTS) throw Unavailable(Reason.LIMIT)
                val post = row()
                post.validate()
                if (!ids.add(post.id)) throw Unavailable(Reason.CONFLICT)
                posts.add(post)
            } while (take(','))
            require(take(']'))
        }
        skipSpace()
        require(pos == source.length)
        return posts
    }

    private fun row(): Post {
        require(take('{'))
        val fields = mutableMapOf<String, Any>()
        repeat(6) { index ->
            if (index > 0) require(take(','))
            val key = string(11)
            require(key !in fields && take(':'))
            fields[key] = when (key) {
                "id" -> string(25)
                "author" -> string(15)
                "url" -> string(6000)
                "text" -> string(2000)
                "likes", "collectedAt" -> number()
                else -> throw Unavailable(Reason.FORMAT)
            }
        }
        require(take('}'))
        return Post(fields["id"] as String, fields["url"] as String, fields["author"] as String,
            fields["text"] as String, fields["likes"] as Long, fields["collectedAt"] as Long)
    }

    private fun number(): Long {
        skipSpace()
        val start = pos
        while (pos < source.length && source[pos] in '0'..'9') {
            require(pos - start < 19)
            pos++
        }
        require(pos > start && (pos == start + 1 || source[start] != '0'))
        return source.substring(start, pos).toLong()
    }

    private fun string(limit: Int): String {
        skipSpace()
        val start = pos
        require(source[pos++] == '"')
        while (true) {
            require(pos - start <= 6 * limit + 1)
            val c = source[pos++]
            require(c >= ' ')
            if (c == '"') break
            if (c == '\\') {
                val escape = source[pos++]
                if (escape == 'u') {
                    repeat(4) { require(source[pos++] in "0123456789abcdefABCDEF") }
                } else require(escape in "\"\\/bfnrt")
            }
        }
        val value = JSONTokener(source.substring(start, pos)).nextValue() as String
        require(value.length <= limit)
        value.encodeToByteArray(throwOnInvalidSequence = true)
        return value
    }

    private fun skipSpace() {
        while (pos < source.length && source[pos] in " \r\n\t") pos++
    }

    private fun take(c: Char): Boolean {
        skipSpace()
        if (source.getOrNull(pos) != c) return false
        pos++
        return true
    }
}
