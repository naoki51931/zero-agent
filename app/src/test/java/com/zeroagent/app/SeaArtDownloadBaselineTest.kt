package com.zeroagent.app

import com.zeroagent.app.SeaArtGenerationEvidence.Asset
import com.zeroagent.app.SeaArtGenerationEvidence.Grid
import com.zeroagent.app.SeaArtGenerationEvidence.Outcome
import com.zeroagent.app.SeaArtGenerationEvidence.Status
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T09 未完了。現行の純粋判定だけを固定する。保存成功や4枚完了は判定しない。
 * 将来の計時は同一端末・JDK・JVM設定で入力を事前構築し、各表を1万周ウォームアップ後、
 * 1万周×10回の判定時間を nanoTime で測る。結果を消費し、検証・I/Oを除き中央値を比較する。
 */
class SeaArtDownloadBaselineTest {
    private val evidence = SeaArtGenerationEvidence

    @Test
    fun fileMetadataMatchesIndependently() {
        data class Row(
            val case: String, val expectedName: String, val name: String,
            val intentMs: Long, val modifiedMs: Long, val matches: Boolean
        )

        val name = "result01.png"
        // 時刻欠落は importer が渡す 0L。同名の複数ファイルを一意に選ぶ処理は対象外。
        val rows = listOf(
            Row("after", name, name, 1000L, 1001L, true),
            Row("old", name, name, 1000L, 999L, false),
            Row("equal", name, name, 1000L, 1000L, false),
            Row("missing modified", name, name, 1000L, 0L, false),
            Row("missing intent", name, name, 0L, 1001L, false),
            Row("renamed", name, "result01 (1).png", 1000L, 1001L, false),
            Row("case differs", name, "Result01.png", 1000L, 1001L, false),
            Row("blank", " ", " ", 1000L, 1001L, false)
        )
        for (row in rows) {
            val actual = evidence.matchesDownload(row.expectedName, row.name, row.intentMs, row.modifiedMs)
            assertEquals(row.case, row.matches, actual)
        }
    }

    @Test
    fun candidateDependsOnDistinctIdsPerGridName() {
        data class Row(val case: String, val grid: Grid?, val selected: Asset?)

        val first = Asset("a", "result01.png")
        val conflict = Asset("b", first.fileName)
        val next = Asset("c", "result02.png")
        val outcome = Outcome(Status.NEW_RESULTS, listOf(first, next))
        fun grid(vararg assets: Asset) = Grid("results", true, assets.toList())

        val rows = listOf(
            Row("unique", grid(first), first),
            Row("same ID repeated", grid(first, first), first),
            Row("same name different IDs", grid(first, conflict), null),
            Row("skip conflict", grid(first, conflict, next), next),
            Row("outcome order", grid(next, first), first),
            Row("no grid", null, null)
        )
        for (row in rows) {
            assertEquals(row.case, row.selected, evidence.uniqueDownloadCandidate(outcome, row.grid))
        }
    }
}
