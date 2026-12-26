package com.zeroagent.app

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Base64

internal object BackupV1 {
    private val plan = setOf("lastPlan", "lastPlanTitle", "planFollowupDraft")
    val names = setOf("apiKey", "objective", "model", "provider", "reasoning", "mode") + plan
    const val iterations = 210_000
    const val limit = 1024 * 1024

    fun read(input: InputStream): ByteArray = input.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = it.read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
            if (count == -1) break
            require(count in 1..(limit - out.size()))
            out.write(buffer, 0, count)
        }
        out.toByteArray()
    }

    private fun fields(bytes: ByteArray, allowed: Set<String>): Map<String, String> {
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        return JsonReader(text.reader()).use { reader ->
            reader.strictness = Strictness.STRICT
            val fields = mutableMapOf<String, String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(name in allowed && name !in fields)
                val number = name == "iterations"
                require(reader.peek() == if (number) JsonToken.NUMBER else JsonToken.STRING)
                val value = reader.nextString()
                require(if (number) value == iterations.toString() else Charsets.UTF_8.newEncoder().canEncode(value))
                fields[name] = value
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT && fields.isNotEmpty())
            fields
        }
    }

    class Envelope(val salt: ByteArray, val iv: ByteArray, val data: ByteArray)

    fun envelope(bytes: ByteArray): Envelope {
        val keys = setOf("format", "kdf", "iterations", "salt", "iv", "data")
        val fields = fields(bytes, keys)
        require(fields.keys == keys && fields["format"] == "zero-agent-settings-v1")
        require(fields["kdf"] == "PBKDF2WithHmacSHA256")
        fun decode(name: String): ByteArray {
            val encoded = fields.getValue(name)
            val decoded = Base64.getDecoder().decode(encoded)
            require(Base64.getEncoder().encodeToString(decoded) == encoded)
            return decoded
        }
        return Envelope(decode("salt"), decode("iv"), decode("data")).also {
            require(it.salt.size == 16 && it.iv.size == 12 && it.data.size >= 16)
        }
    }

    fun settings(bytes: ByteArray, current: Map<String, String>): Map<String, String> {
        val patch = fields(bytes, names)
        val merged = current + patch
        if (plan.any { it in patch } && !patch.keys.containsAll(plan)) {
            // A legacy body alone is safe only without unrelated local metadata.
            require(plan.all { merged[it] == current[it] } ||
                ("lastPlan" in patch && plan.all { it in patch || current[it].isNullOrEmpty() }))
        }
        if ("provider" in patch || "model" in patch) {
            val provider = merged["provider"] ?: "OpenAI"
            val model = merged["model"].orEmpty()
            require(provider in listOf("OpenAI", "Gemini", "Claude", "Grok", "その他"))
            require(model.isEmpty() || provider == providerFor(model))
        }
        patch["mode"]?.let { require(it in listOf("AGENT", "HUMAN", "HYBRID")) }
        patch["reasoning"]?.let { require(it in listOf("low", "medium", "high")) }
        return patch
    }

    fun providerFor(id: String) = when {
        id.startsWith("openai/") -> "OpenAI"
        id.startsWith("google/") && id.contains("gemini", true) -> "Gemini"
        id.startsWith("anthropic/") && id.contains("claude", true) -> "Claude"
        (id.startsWith("x-ai/") || id.startsWith("xai/")) && id.contains("grok", true) -> "Grok"
        else -> "その他"
    }
}

internal class RestoreUnknown : Exception()

internal class RestoreGate {
    var revision = 0L
        private set
    @Volatile var unknown = false
        private set

    fun changed() { revision++ }

    fun commit(expected: Long, write: () -> Boolean) {
        check(!unknown && expected == revision)
        changed()
        unknown = true
        try {
            if (!write()) throw RestoreUnknown()
            unknown = false
        } catch (_: Exception) {
            throw RestoreUnknown()
        }
    }
}
