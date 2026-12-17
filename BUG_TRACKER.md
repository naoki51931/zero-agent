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

<a id="d06-local"></a>
### D06 追加調査｜seaartActionLog（再現済み・保持方針は確認待ち）

基準 main `33a5be554fe5550067cf6104e6a4501e98116140`。同版 README / AGENTS / BUG_TRACKER、[Android Build #334 成功](https://github.com/naoki51931/zero-agent/actions/runs/49262516799)を確認。重要度は中と暫定評価。障害調査で原因が欠け得る。独立ドラフトの結果は当該 PR の Checks 参照。

- LocalSettings のアプリ専用 EncryptedSharedPreferences（zero_agent_settings、apply）。CharacterDraftActivity.kt:70,83,202,210 は表示、明示クリア、開始時置換、起動失敗時追記。最後の式自体は無制限だが通常は開始直後であり、無制限な累積は実証していない。
- SeaArtAndroidFlow.kt:24–29 の trace と ChromeAssistService.kt:830–831 のイベントは末尾12,000 UTF-16単位。キーの読み書きに期限判定やバイト制限なし。イベントとクリアは静的確認。#140 の共有経路は対象外。#165 の24 KiB・7日、#171 の例外分類、#172 の統合案はいずれも未採用の別案。
- Kotlin 2.0.21 / OpenJDK 21 単独 JVM。開始・失敗の実式と trace を抽出。設定はメモリ代替、期間試験だけ時計を置換。正常な日本語と絵文字の追記で開始・失敗全文が残る。365日差でも短い旧行が残る。合計11,999 / 12,000 / 12,001単位はそれぞれ11,999 / 12,000 / 12,000。巨大な合成入力では「あ」11,999個と改行だけが残り UTF-8 35,998 B（暗号化後のディスク量は未測定）。通常長500回でも失敗記録が消え、別の境界では先頭が孤立した下位サロゲートになる。巨大入力の実画面からの到達性は未確認。
- 1件の切詰めは新規情報を捨て、短い反復や再開始での消失を防げない。分割も既存の末尾制限を回避できない。監査対象・優先順位・期限の合意が必要。既存データ移動・削除、アプリ変更なし。実機、暗号化永続化、実サービス未検証。

#### 再現（リポジトリ直下）

実行時は K2JVMCompiler と stdlib を直接クラスパス指定。以下は同版 kotlinc 配布物用の等価手順。出力は 35998 と OK。

```bash
set -eu
src=app/src/main/java/com/zeroagent/app
tmp=$(mktemp -d)
{
cat <<'KT'
private object settings {
    var value = ""
    fun get(k:String):String { check(k=="seaartActionLog"); return value }
    fun put(k:String,v:String) { get(k); value=v }
}
KT
sed -n '/private fun trace(message: String) {/,/^    }/p' "$src/SeaArtAndroidFlow.kt"
sed -n '/private fun trace(message: String) {/,/^    }/p' "$src/SeaArtAndroidFlow.kt" |
sed 's/fun trace(/fun dated(/;s/java.util.Date()/java.util.Date(now)/'
echo 'private var now=0L'
echo 'fun main() {'
sed -n '/settings.put("seaartActionLog", "SeaArt/p' "$src/CharacterDraftActivity.kt"
cat <<'KT'
    val start=settings.value
    check("画面イベント待機中" in start)
    val e=IllegalStateException()
KT
sed -n '/settings.put("seaartActionLog".*Chrome起動失敗/p' "$src/CharacterDraftActivity.kt"
cat <<'KT'
    val failure=settings.value
    check(failure==start+"Chrome起動失敗: IllegalStateException\\n")
    trace("正常な日本語🌸")
    check(settings.value.startsWith(failure) && settings.value.endsWith(" 正常な日本語🌸\n"))
    settings.value=""
    dated("古い記録")
    val old=settings.value
    now=365L*86400000
    dated("新規")
    check(old.isNotEmpty() && settings.value.startsWith(old))
    for (n in 11999..12001) {
        settings.value="前".repeat(n-17)
        trace("あ")
        check(settings.value.length==minOf(n,12000))
    }
    settings.value=failure
    trace("あ".repeat(11999))
    check(settings.value=="あ".repeat(11999)+"\n")
    println(settings.value.toByteArray().size)
    settings.value=failure
    repeat(500) { trace("通常の診断メッセージ") }
    check(settings.value.length==12000 && "Chrome起動失敗" !in settings.value)
    settings.value="🌸"+"あ".repeat(11982)
    trace("あ")
    check(settings.value.first().isLowSurrogate())
    println("OK")
}
KT
} > "$tmp/Probe.kt"
kotlinc "$tmp/Probe.kt" -include-runtime -d "$tmp/probe.jar"
java -jar "$tmp/probe.jar"
```

### D06 #208 続報｜ペア分断のみ部分修正

上記の旧再現手順は b650fd6dd62a6d67fd07685045085cee15d64fd1 で実行する。現在は trace、イベント、タイムアウト、進行時例外の既存4箇所で seaArtActionLogTail を使用。切断の直前が上位かつ直後が下位の場合だけ開始位置を1単位進める。順序、改行、キー、上限、開始・起動失敗・明示クリアは不変。移行なし。

- Kotlin 2.0.21、メモリ代替で新旧 trace を抽出。🌸＋あ11,982個に「あ」を追記し、旧12,000単位の先頭が孤立下位、新11,999単位の先頭が「あ」と確認。
- JUnit 4.13.2 の SeaArtActionLogTailTest 4件成功。日本語・ASCII・絵文字、11,999～12,001、ペア前後と内部、最新失敗の全文と次の追記、既存の孤立単位。再実行は gradle :app:testDebugUnitTest --tests com.zeroagent.app.SeaArtActionLogTailTest。
- git merge-tree で #140 は文書、#171 は文書と ChromeAssistService、#165・#172 はさらに SeaArtAndroidFlow で競合。重複適用せず統合時に再検証する。保持優先度・期限は未解決。実機・実サービス未検証。
