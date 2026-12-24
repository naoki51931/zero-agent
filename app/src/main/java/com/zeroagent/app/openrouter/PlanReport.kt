package com.zeroagent.app.openrouter

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Android JSONObject may coerce decimals to Double. Read the number token separately,
// without imposing the accounting parser's rules on the existing plan decoder.
internal fun planAmount(text: String, model: String): String? = runCatching {
    require(model.isNotBlank())
    val reader = JsonReader(text.reader()).apply { setStrictness(Strictness.STRICT) }
    var matched = false
    var amount: String? = null
    var unit: String? = null
    fun fields(read: (String) -> Unit) {
        val names = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            when (name) {
                "currency", "cost_currency", "unit", "cost_unit" -> {
                    require(reader.peek() == JsonToken.STRING)
                    val value = reader.nextString()
                    require(value == "USD" || value == "credits")
                    require(unit == null || unit == value)
                    unit = value
                }
                else -> read(name)
            }
        }
        reader.endObject()
    }
    fields { key ->
        when (key) {
            "model" -> {
                require(reader.peek() == JsonToken.STRING)
                matched = reader.nextString() == model
            }
            "usage" -> fields { field ->
                if (field == "cost") {
                    require(reader.peek() == JsonToken.NUMBER)
                    val raw = reader.nextString()
                    require(raw.length <= 64 && !raw.startsWith('-'))
                    val number = raw.toBigDecimal().stripTrailingZeros()
                    require(number.scale() in -8..24 && number.precision() - number.scale() <= 9)
                    amount = number.toPlainString()
                } else reader.skipValue()
            }
            else -> reader.skipValue()
        }
    }
    require(matched && reader.peek() == JsonToken.END_DOCUMENT)
    amount?.let { "$it ${unit ?: "credits"}" }
}.getOrNull()

internal enum class PlanKind(val label: String) { INITIAL("初回"), FOLLOWUP("追加回答") }

internal data class PlanReport(val kind: PlanKind? = null, val amount: String? = null) {
    val message get() = "企画生成（${kind?.label ?: "対象不明"}）直近1通信の応答報告額：${amount ?: "不明"}。" +
        "他機能・過去分を含む請求総額ではありません。失敗・不明時も課金の可能性があります。"
}

// Confine ownership and UI writes to the calling screen. Only the local amount
// travels back from IO, even when decoding choices throws.
internal class PlanScreen(private val client: OpenRouterClient, private val show: (PlanReport) -> Unit) {
    private var latest: Any? = null
    private var owner: Any? = null

    fun clear() {
        owner = null
        show(PlanReport())
    }

    suspend fun initial(key: String, model: String, goal: String, effort: String) =
        generate(PlanKind.INITIAL, key, model, goal, effort)

    suspend fun followup(key: String, model: String, objective: String, effort: String, previousPlan: String, answer: String): String {
        val refinedGoal = objective + "\n\n前回の企画・AIの質問:\n" + previousPlan +
            "\n\nユーザーからの回答・追加指示:\n" + answer +
            "\n\n上記の回答を踏まえて、具体的な次のアクションを含む更新版企画を作成してください。"
        return generate(PlanKind.FOLLOWUP, key, model, refinedGoal, effort)
    }

    private suspend fun generate(kind: PlanKind, key: String, model: String, goal: String, effort: String): String {
        val request = Any()
        latest = request
        owner = request
        show(PlanReport(kind))
        var amount: String? = null
        try {
            return client.createPlan(key, model, goal, effort) { amount = it }
        } catch (cancelled: CancellationException) {
            if (owner === request) clear()
            throw cancelled
        } finally {
            currentCoroutineContext().ensureActive()
            if (latest !== request) throw CancellationException("Superseded plan")
            if (owner === request) show(PlanReport(kind, amount))
        }
    }
}
