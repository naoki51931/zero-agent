package com.zeroagent.app

class LocalSettings(service: android.accessibilityservice.AccessibilityService) {
    companion object { val values = mutableMapOf<String, String>() }
    fun get(key: String, default: String = "") = values[key] ?: default
    fun put(key: String, value: String) { values[key] = value }
    fun putAllDurably(vararg pairs: Pair<String, String>): Boolean {
        values.putAll(pairs)
        return true
    }
}
