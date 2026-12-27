package com.zeroagent.app.openrouter

import org.json.JSONTokener

/** Validate before org.json can collapse duplicate fields or accept a prefix. */
internal open class StrictJson(protected val text: String, private val limit: Int = 192000) {
    protected var pos = 0
    private var tokens = 0
    private val number = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    fun requireObject() {
        fields { skip(1) }
        space()
        require(pos == text.length)
    }

    protected fun space() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    protected fun take(c: Char): Boolean {
        space()
        if (text.getOrNull(pos) != c) return false
        pos++
        return true
    }

    protected fun fields(field: (String) -> Unit) {
        require(take('{'))
        if (take('}')) return
        val names = HashSet<String>()
        do {
            val key = string(256)
            require(names.size < 512 && names.add(key) && take(':'))
            field(key)
        } while (take(','))
        require(take('}'))
    }

    protected fun array(item: () -> Unit) {
        require(take('['))
        if (take(']')) return
        var count = 0
        do {
            require(++count <= 4096)
            item()
        } while (take(','))
        require(take(']'))
    }

    protected fun string(decodedLimit: Int): String {
        require(take('"'))
        val start = pos - 1
        while (pos < text.length && pos - start <= limit + 1) {
            val c = text[pos++]
            require(c >= ' ')
            if (c == '"') {
                val value = JSONTokener(text.substring(start, pos)).nextValue() as String
                require(value.length <= decodedLimit)
                var i = 0
                while (i < value.length) {
                    val unit = value[i++]
                    if (unit.isSurrogate()) {
                        require(unit.isHighSurrogate() && i < value.length && value[i++].isLowSurrogate())
                    }
                }
                return value
            }
            if (c == '\\') {
                val escape = text[pos++]
                if (escape == 'u') repeat(4) { require(text[pos++] in "0123456789abcdefABCDEF") }
                else require(escape in "\"\\/bfnrt")
            }
        }
        error("string")
    }

    protected fun skip(depth: Int) {
        require(depth <= 24 && ++tokens <= 250_000)
        space()
        when (text[pos]) {
            '{' -> fields { skip(depth + 1) }
            '[' -> array { skip(depth + 1) }
            '"' -> string(limit)
            't', 'f', 'n' -> {
                val literal = when (text[pos]) { 't' -> "true"; 'f' -> "false"; else -> "null" }
                require(text.startsWith(literal, pos))
                pos += literal.length
            }
            else -> {
                val match = requireNotNull(number.matchAt(text, pos))
                require(match.value.length <= 128)
                pos = match.range.last + 1
            }
        }
    }
}
