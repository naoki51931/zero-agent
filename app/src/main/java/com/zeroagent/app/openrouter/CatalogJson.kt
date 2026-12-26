package com.zeroagent.app.openrouter

import org.json.JSONTokener

/** Validate the entire document. Keep only id/name, never a tree of untrusted metadata. */
internal class CatalogJson(private val text: String) {
    private var pos = 0
    private var tokens = 0
    private val models = linkedMapOf<String, OpenRouterModel>()
    private val modelId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*/[a-zA-Z0-9][a-zA-Z0-9._:~+-]*")
    private val number = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    fun read(): List<OpenRouterModel> {
        fields { key ->
            when (key) {
                "error" -> error("catalog")
                "data" -> array { model() }
                else -> skip(1)
            }
        }
        space()
        require(pos == text.length && models.isNotEmpty())
        return models.values.sortedBy { it.name.lowercase() }
    }

    private fun model() {
        var id: String? = null
        var name: String? = null
        fields { key ->
            when (key) {
                "id" -> id = string(256)
                "name" -> name = string(256)
                else -> skip(3)
            }
        }
        val key = requireNotNull(id)
        require(modelId.matches(key) && key !in models)
        val label = name ?: key
        require(label.isNotBlank() && label.none { it.isISOControl() || it in '\u202a'..'\u202e' })
        models[key] = OpenRouterModel(key, label)
    }

    private fun space() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    private fun take(c: Char): Boolean {
        space()
        if (text.getOrNull(pos) != c) return false
        pos++
        return true
    }

    private fun fields(field: (String) -> Unit) {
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

    private fun array(item: () -> Unit) {
        require(take('['))
        if (take(']')) return
        var count = 0
        do {
            require(++count <= 4096)
            item()
        } while (take(','))
        require(take(']'))
    }

    private fun string(limit: Int): String {
        require(take('"'))
        val start = pos - 1
        while (pos < text.length && pos - start <= 131073) {
            val c = text[pos++]
            require(c >= ' ')
            if (c == '"') {
                val value = JSONTokener(text.substring(start, pos)).nextValue() as String
                require(value.length <= limit)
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

    private fun skip(depth: Int) {
        require(depth <= 24 && ++tokens <= 250_000)
        space()
        when (text[pos]) {
            '{' -> fields { skip(depth + 1) }
            '[' -> array { skip(depth + 1) }
            '"' -> string(131072)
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
