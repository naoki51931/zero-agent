package com.zeroagent.app

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.InputStream
import com.google.gson.stream.JsonWriter
import java.nio.ByteBuffer
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    // Count escaped UTF-8 bytes, not UTF-16 characters. Abort before expanding
    // an oversized value into a complete JSON string or encrypting it.
    private fun json(max: Int, write: JsonWriter.() -> Unit): ByteArray {
        val output = object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                require(length <= max - size())
                super.write(bytes, offset, length)
            }

            override fun write(byte: Int) {
                require(size() < max)
                super.write(byte)
            }
        }
        JsonWriter(output.writer(Charsets.UTF_8)).use {
            it.beginObject()
            it.write()
            it.endObject()
        }
        return output.toByteArray()
    }

    fun payload(screen: Map<String, String>): ByteArray {
        require(screen.size in 1..names.size && names.containsAll(screen.keys))
        val bytes = json(limit / 4 * 3 - 16) {
            for ((key, value) in screen) {
                require(value.length <= limit && Charsets.UTF_8.newEncoder().canEncode(value))
                name(key).value(value)
            }
        }
        require(settings(bytes, emptyMap()) == screen)
        return bytes
    }

    fun encode(salt: ByteArray, iv: ByteArray, encrypted: ByteArray): ByteArray {
        require(salt.size == 16 && iv.size == 12 && encrypted.size in 16..(limit / 4 * 3))
        val base64 = Base64.getEncoder()
        return json(limit) {
            name("format").value("zero-agent-settings-v1")
            name("kdf").value("PBKDF2WithHmacSHA256")
            name("iterations").value(iterations.toLong())
            name("salt").value(base64.encodeToString(salt))
            name("iv").value(base64.encodeToString(iv))
            name("data").value(base64.encodeToString(encrypted))
        }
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
            require(provider in listOf("", "OpenAI", "Gemini", "Claude", "Grok", "その他"))
            require(model.isEmpty() || provider == providerFor(model))
        }
        patch["mode"]?.let { require(it in listOf("", "AGENT", "HUMAN", "HYBRID")) }
        patch["reasoning"]?.let { require(it in listOf("", "low", "medium", "high")) }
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

internal class RestoreGate(initiallyBlocked: Boolean = false, initialRevision: Long = 0L) {
    var revision = initialRevision
        private set
    private val blocked = MutableStateFlow(initiallyBlocked)
    val state = blocked.asStateFlow()
    val unknown get() = blocked.value

    // Never split a durable batch. Reservations and stop records use separate keys.
    fun permitsWrite(keys: Iterable<String>) = !unknown || keys.none { it in BackupV1.names }

    fun changed() { revision++ }

    fun commit(expected: Long, write: () -> Boolean) {
        check(!unknown && expected == revision)
        changed()
        blocked.value = true
        try {
            if (!write()) throw RestoreUnknown()
            blocked.value = false
        } catch (_: Exception) {
            throw RestoreUnknown()
        }
    }
}
