package com.zeroagent.app

/** One generic browser observation, including both model calls and approval time. */
internal class ObservationExpiry(private val token: Int, private val started: Long) {
    fun allows(currentToken: Int, now: Long): Boolean =
        token == currentToken && now >= started && now - started in 0L until 60_000L
}
