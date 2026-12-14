package com.zeroagent.app

internal object SeaArtModelTitle {
    private val separators = Regex("""[\s_\-]+""")
    private fun normalize(value: String) = value.lowercase(java.util.Locale.ROOT).replace(separators, "")

    fun singleLabel(text: String?, description: String?): String {
        val fields = listOfNotNull(text, description).map { it.trim() }.filter { it.isNotEmpty() }
        return fields.distinctBy(::normalize).singleOrNull().orEmpty()
    }

    fun unique(target: String, labels: List<String>): Boolean {
        val expected = normalize(target)
        return expected.isNotEmpty() && labels.count { normalize(it) == expected } == 1
    }

    // Veto only. An old positive must never fall through to a new selector click.
    fun wouldHaveAdvanced(target: String, labels: List<String>): Boolean =
        normalize(labels.joinToString(" ")).contains(normalize(target))
}
