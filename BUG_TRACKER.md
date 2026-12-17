# Zero Agent 2.0 — 96項目調査台帳

全件が再現済みではない。S04は4枚固定の正式仕様なので除外。各項目に対象コード、重要度、再現条件、調査根拠、修正、PR、CI、実機結果、残課題を追記する。初期状態は未調査（既存対策の再評価を含む）。

状態: 未調査 / 調査中 / 再現済み / 修正中 / 実装済み / CI合格 / 実機検証済み / 解決済み / 問題なし / 確認待ち。

## S
- [ ] S01：正規CDN（未調査）
- [ ] S02：URL欠落（未調査）
- [ ] S03：旧画像画面外（未調査）
- [ ] S05：保存名変更（未調査）
- [ ] S06：生成中表示欠落（未調査）
- [ ] S07：認証復帰（未調査）
- [ ] S08：モデル表記（未調査）
- [ ] S09：LoRA検証（未調査）
- [ ] S10：プロンプト照合（未調査）
- [ ] S11：生成ボタン（未調査）
- [ ] S12：更新日時欠落（未調査）
- [ ] S13：保存権限（未調査）
- [ ] S14：保存復旧（未調査）
- [ ] S15：長時間生成（未調査）

## X
- [ ] X01：ID変更（未調査）
- [ ] X02：言語差（未調査）
- [ ] X03：タップ後入力可能・フォーカス確認（未調査）
- [ ] X04：検索確定（未調査）
- [ ] X05：結果見出し欠落（未調査）
- [ ] X06：通信遅延（未調査）
- [ ] X07：投稿URL（未調査）
- [ ] X08：いいね表記（未調査）
- [ ] X09：取りこぼし（未調査）
- [ ] X10：画像と本文収集分離（未調査）
- [ ] X11：画像関連付け（未調査）
- [ ] X12：AI推定不一致（未調査）
- [ ] X13：認証制限（未調査）

## L
- [ ] L01：モデル変更（未調査）
- [ ] L02：画像対応（未調査）
- [ ] L03：不正候補（未調査）
- [ ] L04：構造化応答（未調査）
- [ ] L05：タイムアウト（未調査）
- [ ] L06：打ち切り（未調査）
- [ ] L07：残高（未調査）
- [ ] L08：レート制限（未調査）
- [ ] L09：料金上限（未調査）
- [ ] L10：通信統一（未調査）
- [ ] L11：誤達成（未調査）
- [ ] L12：画面内命令防御（未調査）

## A
- [ ] A01：省電力（未調査）
- [ ] A02：消灯（未調査）
- [ ] A03：ロック（未調査）
- [ ] A04：サービス終了（未調査）
- [ ] A05：再接続（未調査）
- [ ] A06：再起動（未調査）
- [ ] A07：メモリ（未調査）
- [ ] A08：回転（未調査）
- [ ] A09：解像度（未調査）
- [ ] A10：画像取得互換（未調査）
- [ ] A11：通知着信（未調査）
- [ ] A12：発熱電池（未調査）

## E
- [ ] E01：排他（未調査）
- [ ] E02：古い観測（未調査）
- [ ] E03：受付と成功分離（未調査）
- [ ] E04：直前検証（未調査）
- [ ] E05：停止キャンセル（未調査）
- [ ] E06：無限反復（未調査）
- [ ] E07：復旧上限（未調査）
- [ ] E08：AI候補照合（未調査）
- [ ] E09：古い記憶（未調査）
- [ ] E10：誤学習（未調査）
- [ ] E11：中断永続化（未調査）
- [ ] E12：重複防止（未調査）
- [ ] E13：専用汎用切替（未調査）
- [ ] E14：原因別復旧（未調査）
- [ ] E15：クラス分割（未調査）

## D
- [ ] D01：強制終了保存（未調査）
- [ ] D02：原子更新（未調査）
- [ ] D03：JSON破損（未調査）
- [ ] D04：同時書込（未調査）
- [ ] D05：画像容量（未調査）
- [ ] D06：ログ保持（未調査）
- [ ] D07：形式互換（未調査）
- [ ] D08：画像投稿関連（未調査）
- [ ] D09：APIキー（未調査）
- [ ] D10：バックアップ（未調査）

## U
- [ ] U01：操作表示（未調査）
- [ ] U02：エラー表示（未調査）
- [ ] U03：一時停止（未調査）
- [ ] U04：再開（未調査）
- [ ] U05：通信進捗（未調査）
- [ ] U06：連打（未調査）
- [ ] U07：Activity再生成（未調査）
- [ ] U08：小画面（未調査）
- [ ] U09：料金表示（未調査）
- [ ] U10：手動引継ぎ（未調査）

## T
- [ ] T01：X実E2E（未調査）
- [ ] T02：SeaArt実認証（未調査）
- [ ] T03：実生成4枚保存（未調査）
- [ ] T04：Opus実通信（未調査）
- [ ] T05：複数Android版（未調査）
- [ ] T06：長時間（未調査）
- [ ] T07：再起動復旧（未調査）
- [ ] T08：通信障害（未調査）
- [ ] T09：新旧比較（未調査）
- [ ] T10：公開管理（未調査）


### U05 手動画像AI判定の終了表示（部分調査）

U05 部分調査。main 33a5be554fe5550067cf6104e6a4501e98116140（[Android Build 成功](https://github.com/naoki51931/zero-agent/actions/runs/49262516799)）から独立。#166 の初回企画生成は対象外。

手動画像AI判定のコールバックとボタン条件を抜き出した単独JVM試験で、成功・待機中のジョブ取消・タイムアウト例外・一般例外の全てで確認中表示が解消し、再操作可能。取消時は既存の失敗表示。残留未再現のため文書追記のみ。試験は通常CI外。通信、実機、Compose描画、実際の通信中断は未検証。

重要度は暫定で中。MainActivity.kt の chooseVisionScreenshot の if ブロックと enabled 式をそのまま使用。Compose 状態は変数、判定器は CompletableDeferred に置換。画像選択取消で開始せず、待機中は確認中・ボタン無効・二重受付なし。取消後の遅延成功も反映されなかった。ジョブ開始前の破棄、画面再生成、実時間の期限判定は対象外。U05 全体は未完了。

以下を Probe.kt に保存。JVM 21、Kotlin 2.1.20、kotlinx-coroutines-core-jvm 1.8.0 で実行。依存 jar を同じディレクトリに置く。

```sh
kotlinc Probe.kt -cp kotlinx-coroutines-core-jvm-1.8.0.jar -include-runtime -d probe.jar
java -cp probe.jar:kotlinx-coroutines-core-jvm-1.8.0.jar ProbeKt
```

```kotlin
import kotlinx.coroutines.*
import java.net.SocketTimeoutException

val context = Unit
val apiKey = "fixture"
val model = "fixture"
val objective = "fixture"
val visionQuery = "fixture"
var visionReviewBusy = false
var visionReviewStatus = ""
lateinit var response: CompletableDeferred<String>
var calls = 0
class ResearchVisionReviewer(context: Unit) {
    suspend fun review(vararg args: String): String {
        calls++
        return response.await()
    }
}
fun main() = runBlocking {
    val scope = this
    fun enabled() = !visionReviewBusy && apiKey.isNotBlank() && model.isNotBlank() && visionQuery.isNotBlank()
    fun pick(uri: String?) {
        if (uri != null && !visionReviewBusy) {
            visionReviewBusy = true
            visionReviewStatus = "画像をAIで確認中（選択した画像はOpenRouterに送信されます）"
            scope.launch {
                try {
                    visionReviewStatus = ResearchVisionReviewer(context).review(
                        apiKey, model, objective, visionQuery, uri.toString())
                    visionReviewStatus = "画面単位のAI参考判定（投稿の検証済み扱いにはしません）: " + visionReviewStatus
                } catch (e: Exception) {
                    visionReviewStatus = "画像AI判定失敗: " + (e.message ?: "不明なエラー")
                } finally { visionReviewBusy = false }
            }
        }
    }
    pick(null)
    check(enabled() && visionReviewStatus.isEmpty() && calls == 0)
    for (event in listOf("success", "cancel", "timeout", "failure")) {
        response = CompletableDeferred()
        val before = calls
        pick("fixture")
        pick("duplicate")
        yield()
        check(calls == before + 1 && !enabled() && visionReviewBusy)
        check(visionReviewStatus.contains("確認中"))
        val job = coroutineContext.job.children.single()
        when (event) {
            "success" -> response.complete("OK")
            "cancel" -> job.cancel(CancellationException(event))
            "timeout" -> response.completeExceptionally(SocketTimeoutException(event))
            else -> response.completeExceptionally(IllegalStateException(event))
        }
        job.join()
        if (event == "cancel") {
            check(job.isCancelled)
            response.complete("late")
            yield()
        }
        check(!visionReviewBusy && enabled() && "確認中" !in visionReviewStatus)
        check(visionReviewStatus == if (event == "success")
            "画面単位のAI参考判定（投稿の検証済み扱いにはしません）: OK"
            else "画像AI判定失敗: " + event)
        println("$event $visionReviewStatus")
    }
}
```
