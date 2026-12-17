package com.zeroagent.app

// Android JSONTokener also accepts comments, unquoted strings and missing values.
// Check the grammar before interpreting a malformed array as a preview.
internal class DraftJsonSyntax(private val text: String) {
    private var pos = 0

    private fun peek(): Char? {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
        return text.getOrNull(pos)
    }

    private fun take(c: Char): Boolean {
        if (peek() != c) return false
        pos++
        return true
    }

    fun isArray() = peek() == '[' && value(0) && peek() == null

    private fun token(pattern: Regex): Boolean {
        val match = pattern.matchAt(text, pos) ?: return false
        pos = match.range.last + 1
        return true
    }

    private fun value(depth: Int): Boolean {
        if (depth > 128) return false
        val open = peek()
        if (open == '"') return token(string)
        if (open != '[' && open != '{') return token(literal)
        pos++
        val close = if (open == '[') ']' else '}'
        if (take(close)) return true
        do {
            if (open == '{' && (peek() != '"' || !token(string) || !take(':'))) return false
            if (!value(depth + 1)) return false
        } while (take(','))
        return take(close)
    }

    private companion object {
        val string = Regex("""["](?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+["]""")
        val literal = Regex("""true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")
    }
}
