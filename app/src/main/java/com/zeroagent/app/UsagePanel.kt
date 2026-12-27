package com.zeroagent.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*

@Composable
internal fun UsagePanel() {
    val view by usageJournal.state.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodySmall
    Text("OpenRouter 利用状況（起動中の全機能・依頼開始順）", style = MaterialTheme.typography.labelLarge)
    Text("サービス申告値です。請求確定額ではありません。料金不明でも課金の可能性があります。", style = style)
    Text("見積り不明・強制料金上限は未検証。プロセス終了後は以前の料金不明分も復元できません。", style = style)
    if (view.exhausted) Text("依頼番号の上限以降は記録できません。料金不明です。", style = style)
    if (view.pending > 0 || view.unknown > 0) {
        Text("設定変更前を含む進行中 ${view.pending}件・料金不明 ${view.unknown}件", style = style)
    }
    if (view.rows.isEmpty()) {
        Text(if (view.reset || view.exhausted) "設定変更前の明細は非表示です" else "今回の起動後はAI依頼の通信未開始。以前の課金状況は不明です", style = style)
    } else {
        view.rows.take(if (expanded) 6 else 1).forEach { Text(it.display(), style = style) }
        if (view.rows.size > 1) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "直近の1件を表示" else "依頼別に表示（最大6件）")
        }
    }
}
