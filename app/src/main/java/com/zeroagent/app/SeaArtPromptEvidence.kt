package com.zeroagent.app

/** Match complete composer text only. Never confirm a preview or another editable control. */
internal object SeaArtPromptEvidence {
    private val composer = Regex("""(?i)(?:\bprompt\b|プロンプト|何を創造)""")
    private val unrelated = Regex("""(?i)(?:\b(?:search|url|address|lora|model)\b|検索|アドレス|モデル)""")

    fun uniqueComposer(metadata: List<String>): Int? =
        metadata.indices.filter { composer.containsMatchIn(metadata[it]) && !unrelated.containsMatchIn(metadata[it]) }
            .singleOrNull()

    fun matches(expected: String, observed: String?): Boolean =
        expected.isNotBlank() && observed != null && normalize(expected) == normalize(observed)

    private fun normalize(value: String): String = value.replace("\r\n", "\n")
}
