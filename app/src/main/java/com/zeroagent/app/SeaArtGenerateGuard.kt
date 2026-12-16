package com.zeroagent.app

/** Veto only. The existing scan still determines the action and its coordinates. */
internal object SeaArtGenerateGuard {
    data class Evidence<T : Any>(
        val source: T, val label: String, val bounds: String,
        val owner: T?, val ownerLabel: String?, val ownerBounds: String?,
        val usable: Boolean, val clickable: Boolean
    )

    fun <T : Any> allows(evidence: List<Evidence<T>>, selected: T?): Boolean {
        val owner = evidence.firstOrNull()?.owner ?: return false
        return (selected == null || selected == owner) &&
            evidence.all { it.usable && it.owner == owner && (selected == null || it.clickable) }
    }

    fun <T : Any> unchanged(before: List<Evidence<T>>, read: (T) -> Evidence<T>?): Boolean =
        before.isNotEmpty() && before.all { read(it.source) == it }
}
