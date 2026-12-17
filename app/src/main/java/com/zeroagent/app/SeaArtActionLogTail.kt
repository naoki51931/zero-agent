package com.zeroagent.app

private const val ACTION_LOG_LIMIT = 12_000

internal fun String.seaArtActionLogTail(): String {
    val start = length - ACTION_LOG_LIMIT
    if (start <= 0) return this
    // Only skip the low surrogate when this cut separates a valid pair.
    val splitsPair = this[start - 1].isHighSurrogate() && this[start].isLowSurrogate()
    return substring(if (splitsPair) start + 1 else start)
}
