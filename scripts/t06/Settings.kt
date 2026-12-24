package com.zeroagent.app

object Clock { var now = 1700000000000L }

class LocalSettings(private val context: android.content.Context) {
    fun get(key: String) = context.values[key].orEmpty()
    fun put(key: String, value: String) { context.values[key] = value }
    fun putAllDurably(vararg writes: Pair<String, String>): Boolean {
        context.values.putAll(writes)
        return true
    }
}
