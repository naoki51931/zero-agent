package com.zeroagent.app

/** Configuration and redraw handoff only. Never read or write an applied generation request. */
internal class RepeatDrafts(inputs: Map<String, String> = emptyMap()) {
    private val counts = buildMap<String, Int> {
        for ((id, text) in inputs) {
            val count = text.toIntOrNull() ?: continue
            if (id.isNotBlank() && count in 2..20 && text == count.toString()) {
                put(id, count)
            }
        }
    }

    fun initialText(id: String): String = (counts[id] ?: 1).toString()
}
