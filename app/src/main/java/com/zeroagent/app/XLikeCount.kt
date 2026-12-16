package com.zeroagent.app

/** A visible abbreviation identifies a scale, never the underlying exact count. */
internal data class XLikeCount(val value: Long, val estimated: Boolean) {
    companion object {
        private const val SPACE = "[ 　\u00a0]*"
        private const val NAME = "(?:[Ll][Ii][Kk][Ee][Ss]?|いいね)"
        private val prefix = Regex("$NAME$SPACE[:：]?$SPACE(.+)")
        private val suffix = Regex("(.+?)$SPACE(?:$NAME|件のいいね)")
        // Rejection only. Never recover a value from a fragment or from prose.
        private const val GAP = """[\s　\u00a0]*+"""
        private const val NUMBER_START = """(?:[+＋−－-]$GAP)?[.,，．]?[0-9０-９]"""
        private const val NUMBER_TAIL = """[0-9０-９.,，．\s　\u00a0_eE+\u200B-]*+(?:[KkMmBb万億K]$GAP)?"""
        private val numericLabel = Regex(
            """(?:^|[,，、;])$GAP(?:$NAME$GAP[:：]?$GAP$NUMBER_START|""" +
                """$NUMBER_START$NUMBER_TAIL(?:$NAME|件のいいね)(?=$|[\s,，、;]))"""
        )
        private val integer = Regex("[0-9]+|[1-9][0-9]{0,2}(?:,[0-9]{3})+")
        private val scaled = Regex("""([0-9]+(?:\.[0-9]+)?)$SPACE([KkMmBb万億])""")

        private fun String.stripSpaces() = trim(' ', '　', '\u00a0')

        fun label(raw: String): XLikeCount? {
            if (raw.length > 128) return null
            val line = raw.stripSpaces()
            val match = prefix.matchEntire(line) ?: suffix.matchEntire(line) ?: return null
            return number(match.groupValues[1])
        }

        /** A malformed second metric must not disappear beside a valid one. */
        fun singleLabel(lines: Sequence<String>): XLikeCount? {
            var result: XLikeCount? = null
            for (line in lines) {
                val token = line.stripSpaces()
                val count = label(token)
                if (count == null) {
                    if (numericLabel.containsMatchIn(token)) return null
                    continue
                }
                if (result != null && result != count) return null
                result = count
            }
            return result
        }

        fun number(raw: String): XLikeCount? {
            if (raw.length > 128) return null
            val token = buildString {
                for (c in raw.stripSpaces()) append(when (c) {
                    in '０'..'９' -> '0' + (c - '０')
                    '，' -> ','
                    '．' -> '.'
                    else -> c
                })
            }
            if (integer.matches(token)) {
                return token.replace(",", "").toLongOrNull()?.let { XLikeCount(it, false) }
            }
            // Never guess whether a comma in an abbreviation is a decimal separator.
            val match = scaled.matchEntire(token) ?: return null
            val power = when (match.groupValues[2]) {
                "K", "k" -> 3
                "M", "m" -> 6
                "B", "b" -> 9
                "万" -> 4
                "億" -> 8
                else -> return null
            }
            return try {
                XLikeCount(match.groupValues[1].toBigDecimal().movePointRight(power).longValueExact(), true)
            } catch (_: ArithmeticException) {
                null
            }
        }
    }
}
