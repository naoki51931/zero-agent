package com.zeroagent.app

/** A single fixed lifetime per log. Appending never renews older diagnostics. */
internal class SeaArtActionLog(
    private val read: () -> Pair<String, String>,
    private val write: (String, String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) {
    companion object {
        private val lock = Any() // Shared by activity, service and flow instances.
        const val MAX_BYTES = 24 * 1024
        const val LIFETIME = 7 * 24 * 60 * 60_000L

        private fun bounded(text: String): String {
            // Keep the previous UTF-16 ceiling too. Walk back by whole code points.
            var start = text.length
            var remaining = MAX_BYTES
            while (start > 0) {
                val cp = text.codePointBefore(start)
                val width = Character.charCount(cp)
                remaining -= when {
                    cp <= 0x7f -> 1
                    cp <= 0x7ff -> 2
                    cp <= 0xffff -> 3
                    else -> 4
                }
                if (remaining < 0 || text.length - start + width > 12000) break
                start -= width
            }
            return text.substring(start)
        }
    }

    fun append(message: String) { update(message, false) }
    fun replace(message: String): Boolean = update(message, true) != null
    fun display(): String? = update("", false)

    private fun update(message: String, replace: Boolean): String? = synchronized(lock) {
        try {
            val now = clock()
            val (old, stamp) = if (replace) "" to "" else read()
            // Untimed legacy strings get one window from their first access.
            val since = stamp.toLongOrNull()?.takeIf { it >= 0 } ?: now
            val expired = now < since || now - since >= LIFETIME
            val retained = if (expired) "" else old
            val result = bounded(bounded(retained) + bounded(message))
            val next = when {
                result.isEmpty() -> ""
                retained.isEmpty() -> now.toString()
                else -> since.toString()
            }
            if (replace || result != old || stamp != next) {
                try {
                    write(result, next)
                } catch (_: Exception) {
                    // A failed migration must not hide readable legacy text.
                    if (replace || message.isNotEmpty()) return@synchronized null
                }
            }
            result
        } catch (_: Exception) {
            null
        }
    }
}
