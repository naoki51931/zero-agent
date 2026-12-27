package com.zeroagent.app

import com.zeroagent.app.openrouter.StrictJson
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class UsagePurpose(val label: String) {
    PLAN("企画"), UPDATE("回答更新"), ACTION("操作提案"), GOAL("目標判定"),
    IMAGE("画面解析"), REVIEW("画像判定"), LIKES("数値抽出"), DRAFT("キャラ案"), OTHER("AI処理")
}

internal class PlanUsage(val purpose: UsagePurpose) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PlanUsage>
}

internal enum class UsageStatus(val label: String) {
    NOT_SENT("通信未開始"), PENDING("進行中"), REPORTED("サービス申告"),
    ABSENT("利用情報なし"), NULL_VALUE("値なし"), TYPE("形式不正"), NEGATIVE("負数"),
    RANGE("表現範囲外"), UNIT("通貨・単位未確認"), CONFLICT("申告矛盾"), NO_ID("応答ID未確認"),
    DUPLICATE("応答ID重複"), CAPACITY("照合件数超過"), PREVIOUS("設定変更前"),
    CANCELLED("取消"), TIMEOUT("時間超過"), HTTP("HTTP失敗"), TRANSPORT("通信結果不明"),
    INVALID("応答不正"), OVERSIZED("応答上限超過")
}

internal data class UsageReport(
    val status: UsageStatus,
    val amount: String? = null,
    val tokens: String? = null
)

internal data class UsageRow(val number: Long, val purpose: UsagePurpose, val report: UsageReport) {
    val status get() = report.status
    fun display(): String {
        val detail = when (status) {
            UsageStatus.PENDING, UsageStatus.NOT_SENT -> status.label
            UsageStatus.REPORTED -> "サービス申告 ${report.amount}"
            else -> "料金不明（${status.label}）"
        }
        return "#$number ${purpose.label}　$detail" + (report.tokens?.let { "　申告トークン $it" } ?: "")
    }
}

internal data class UsageView(
    val rows: List<UsageRow> = emptyList(), val pending: Long = 0, val unknown: Long = 0,
    val reset: Boolean = false, val exhausted: Boolean = false
)

/** Process-local observations only. No prices, reservations, authorizations or billing totals. */
internal class UsageJournal(private val capacity: Int = 4096) {
    private var serial = 0L
    private var retiredThrough = 0L
    private val updates = MutableStateFlow(UsageView())
    val state = updates.asStateFlow()
    private data class Claim(val number: Long, var known: Boolean)
    private val receipts = mutableMapOf<String, Claim>()

    // Identity is the capability. A number alone cannot close another request.
    internal class Ticket(val number: Long)
    private val active = mutableSetOf<Ticket>()

    @Synchronized fun start(purpose: UsagePurpose): Ticket {
        val old = updates.value
        if (serial == Long.MAX_VALUE) {
            updates.value = old.copy(exhausted = true)
            return Ticket(0) // observation unavailable, never registered
        }
        val ticket = Ticket(++serial)
        active.add(ticket)
        val row = UsageRow(serial, purpose, UsageReport(UsageStatus.PENDING))
        updates.value = old.copy(rows = listOf(row) + old.rows.take(5), pending = active.size.toLong())
        return ticket
    }

    @Synchronized fun settingsChanged() {
        if (serial == 0L) return
        retiredThrough = serial
        updates.value = updates.value.copy(rows = emptyList(), reset = true)
    }

    @Synchronized fun finish(ticket: Ticket, result: UsageReport, receipt: String? = null) {
        if (!active.remove(ticket)) return
        val old = updates.value
        var rows = old.rows
        var unknown = old.unknown
        var report = result
        if (ticket.number <= retiredThrough && result.status != UsageStatus.NOT_SENT)
            report = UsageReport(UsageStatus.PREVIOUS)
        if (receipt != null && ticket.number > retiredThrough) {
            val prior = receipts[receipt]
            when {
                prior != null -> {
                    report = UsageReport(UsageStatus.DUPLICATE)
                    // Late replies cannot revise a more recent observation.
                    if (prior.number < ticket.number && prior.number > retiredThrough) {
                        if (prior.known) unknown++
                        prior.known = false
                        rows = rows.map { if (it.number == prior.number) it.copy(report = report) else it }
                    }
                }
                receipts.size >= capacity -> report = UsageReport(UsageStatus.CAPACITY)
                else -> receipts[receipt] = Claim(ticket.number, report.status == UsageStatus.REPORTED)
            }
        } else if (report.status == UsageStatus.REPORTED) report = UsageReport(UsageStatus.NO_ID)
        if (report.status != UsageStatus.NOT_SENT && report.status != UsageStatus.REPORTED) unknown++
        // Never reinsert an evicted or retired row, or move a late reply ahead of a newer request.
        rows = rows.map { if (it.number == ticket.number) it.copy(report = report) else it }
        updates.value = old.copy(rows = rows, pending = active.size.toLong(), unknown = unknown)
    }
}

internal val usageJournal = UsageJournal()

/** Read the numeric lexemes, never JSONObject's floating point conversion. Only after envelope validation. */
internal class ReportedUsage(text: String) : StrictJson(text) {
    private val values = mutableMapOf<String, String>()
    private val units = mutableListOf<String>()
    private var usageStatus: UsageStatus? = UsageStatus.ABSENT
    private var identity: String? = null
    private val unitNames = setOf("currency","cost_currency","unit","cost_unit")
    private val tokenNames = listOf("prompt_tokens","completion_tokens","total_tokens")

    private fun raw(depth: Int): String {
        space()
        val start = pos
        skip(depth)
        return text.substring(start, pos)
    }

    private fun readFields() {
        fields { name ->
            when (name) {
                "id" -> {
                    val value = raw(1)
                    if (value.startsWith('"')) {
                        val id = org.json.JSONTokener(value).nextValue() as String
                        if (id.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                            identity = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
                                .toString(Charsets.ISO_8859_1)
                        }
                    }
                }
                "usage" -> {
                    space()
                    if (text[pos] != '{') {
                        usageStatus = if (raw(1) == "null") UsageStatus.NULL_VALUE else UsageStatus.TYPE
                    } else {
                        usageStatus = null
                        fields { field ->
                            when (field) {
                                in unitNames -> units.add(raw(2))
                                "cost", in tokenNames -> values[field] = raw(2)
                                else -> skip(2)
                            }
                        }
                    }
                }
                in unitNames -> units.add(raw(1))
                else -> skip(1)
            }
        }
    }

    fun read(): Pair<UsageReport, String?> = try {
        readFields()
        report() to identity
    } catch (_: Exception) {
        UsageReport(UsageStatus.INVALID) to identity
    }

    private fun report(): UsageReport {
        usageStatus?.let { return UsageReport(it) }
        if (identity == null) return UsageReport(UsageStatus.NO_ID)
        var tokens: String? = null
        if (tokenNames.any { it in values }) {
            val counts = tokenNames.map {
                val raw = values[it] ?: return UsageReport(UsageStatus.ABSENT)
                if (raw == "null") return UsageReport(UsageStatus.NULL_VALUE)
                if (raw.startsWith('-')) return UsageReport(UsageStatus.NEGATIVE)
                if (!raw.matches(Regex("[0-9]+"))) return UsageReport(UsageStatus.TYPE)
                if (raw.length > 15) return UsageReport(UsageStatus.RANGE)
                raw.toLong()
            }
            if (counts[0]+counts[1] != counts[2]) return UsageReport(UsageStatus.CONFLICT)
            tokens = "入力${counts[0]}・出力${counts[1]}・計${counts[2]}"
        }
        fun unknown(reason: UsageStatus) = UsageReport(reason, tokens = tokens)
        val cost = values["cost"] ?: return unknown(UsageStatus.ABSENT)
        if (cost == "null") return unknown(UsageStatus.NULL_VALUE)
        if (cost.startsWith('-')) return unknown(UsageStatus.NEGATIVE)
        if (cost.first() !in '0'..'9') return unknown(UsageStatus.TYPE)
        if (cost.length > 64) return unknown(UsageStatus.RANGE)
        val decimal = cost.toBigDecimalOrNull() ?: return unknown(UsageStatus.RANGE)
        // Bound representation before expansion. These are not spending or generation limits.
        if (decimal.precision() > 32 || decimal.scale() !in -12..24 ||
            decimal.precision() - decimal.scale() > 12) return unknown(UsageStatus.RANGE)
        if (units.distinct().size > 1) return unknown(UsageStatus.CONFLICT)
        val unit = when (units.firstOrNull()) {
            "\"USD\"" -> "USD"
            "\"credits\"" -> "credits"
            else -> return unknown(UsageStatus.UNIT)
        }
        return UsageReport(UsageStatus.REPORTED, "${decimal.toPlainString()} $unit", tokens)
    }
}
