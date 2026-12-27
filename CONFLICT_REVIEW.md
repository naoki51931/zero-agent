# #293 追補　統合承認前の差分レビュー

**推奨**　最初に #288 の投稿ファイル保全だけを審査する。最大の手戻りは #292 と #294。設定復元の世代管理と通信取消を別々に取り込むと、旧応答による上書きと起動時GETが再発し得る。入口仕様を先に決める。実コード結合は全段階で本人承認待ち。

[旧表の固定点](https://github.com/naoki51931/zero-agent/tree/42a4233266f9e0e6c65389b072a2a3671e607ae3) の96行・186行は履歴。今回の基点は [main e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c](https://github.com/naoki51931/zero-agent/tree/e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c)。同じSHAの [README](https://github.com/naoki51931/zero-agent/blob/e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c/README.md#L1)、[AGENTS](https://github.com/naoki51931/zero-agent/blob/e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c/AGENTS.md#L1)、[BUG_TRACKER](https://github.com/naoki51931/zero-agent/blob/e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c/BUG_TRACKER.md#L1) を再照合。push [Build 50315069409](https://github.com/naoki51931/zero-agent/actions/runs/50315069409) と [Smoke 50315069436](https://github.com/naoki51931/zero-agent/actions/runs/50315069436) のジョブ・工程は成功。既存mainでは署名・公開も実行される。今回はCIを起動していない。S04除外、スマホ単体、1セット4枚固定、unknownの課金操作・送信・生成・DLを再送しない。

## 固定HEADと独立CI

[旧新SHA・job・工程の一覧](REVIEW_HEADS.csv)。リンクは各1回の手動Android Build成功。offline JVM、debug APK作成、upload成功、署名関連と公開5工程skip。主6本と #249/270/271/284 はpush・pull_request 0件。手動Buildの成功から個別JUnit件数、通常Smoke、実機試験を推定しない。以下の模擬数は各PRで報告された比較結果で、今回の再実行はない。

PR|固定HEAD|旧表比|手動Run
---|---|---|---
[#288](https://github.com/naoki51931/zero-agent/pull/288)|[8c2fcf3c1b819d9077ac67ad3693e81ac73e531a](https://github.com/naoki51931/zero-agent/commit/8c2fcf3c1b819d9077ac67ad3693e81ac73e531a)|更新|[52031357593](https://github.com/naoki51931/zero-agent/actions/runs/52031357593)
[#289](https://github.com/naoki51931/zero-agent/pull/289)|[ed68fbda95927733bf310766240a52bb4419e705](https://github.com/naoki51931/zero-agent/commit/ed68fbda95927733bf310766240a52bb4419e705)|更新|[52024522798](https://github.com/naoki51931/zero-agent/actions/runs/52024522798)
[#290](https://github.com/naoki51931/zero-agent/pull/290)|[187a2899b699d33669bcbb954babd177bdbc8ac6](https://github.com/naoki51931/zero-agent/commit/187a2899b699d33669bcbb954babd177bdbc8ac6)|更新|[51971487894](https://github.com/naoki51931/zero-agent/actions/runs/51971487894)
[#291](https://github.com/naoki51931/zero-agent/pull/291)|[b1c9e33079b81948243d6d6400f33c5b8543b27d](https://github.com/naoki51931/zero-agent/commit/b1c9e33079b81948243d6d6400f33c5b8543b27d)|更新|[52014055219](https://github.com/naoki51931/zero-agent/actions/runs/52014055219)
[#292](https://github.com/naoki51931/zero-agent/pull/292)|[2eca27323298cdbab73e11358dfb147c3386c464](https://github.com/naoki51931/zero-agent/commit/2eca27323298cdbab73e11358dfb147c3386c464)|更新|[52010926837](https://github.com/naoki51931/zero-agent/actions/runs/52010926837)
[#294](https://github.com/naoki51931/zero-agent/pull/294)|[92a52ebe0408a36b1f3af79b0c15e4bed97640d7](https://github.com/naoki51931/zero-agent/commit/92a52ebe0408a36b1f3af79b0c15e4bed97640d7)|新規|[52020888434](https://github.com/naoki51931/zero-agent/actions/runs/52020888434)
[#249](https://github.com/naoki51931/zero-agent/pull/249)|[0e4158e98b2550828896cf1e944a6bc0cfc15ca0](https://github.com/naoki51931/zero-agent/commit/0e4158e98b2550828896cf1e944a6bc0cfc15ca0)|更新|[51974785403](https://github.com/naoki51931/zero-agent/actions/runs/51974785403)
[#270](https://github.com/naoki51931/zero-agent/pull/270)|[9cf6f40ce6c95c6b2a3b004e90aa11cd51454205](https://github.com/naoki51931/zero-agent/commit/9cf6f40ce6c95c6b2a3b004e90aa11cd51454205)|更新|なし
[#271](https://github.com/naoki51931/zero-agent/pull/271)|[71b0c10017e194735d04d35b5c9afb5985e28d55](https://github.com/naoki51931/zero-agent/commit/71b0c10017e194735d04d35b5c9afb5985e28d55)|更新|[52006940640](https://github.com/naoki51931/zero-agent/actions/runs/52006940640)
[#284](https://github.com/naoki51931/zero-agent/pull/284)|[93b61b055ecff1c5abd370825b5e716ff23ebe92](https://github.com/naoki51931/zero-agent/commit/93b61b055ecff1c5abd370825b5e716ff23ebe92)|更新|[51999527686](https://github.com/naoki51931/zero-agent/actions/runs/51999527686)
[#285](https://github.com/naoki51931/zero-agent/pull/285)|[f4f0f45901d95810d04247048fe1fb63c30b127d](https://github.com/naoki51931/zero-agent/commit/f4f0f45901d95810d04247048fe1fb63c30b127d)|同一|[51895928861](https://github.com/naoki51931/zero-agent/actions/runs/51895928861)
[#286](https://github.com/naoki51931/zero-agent/pull/286)|[067dfbc9f23c11c54eeefa330ce8252825029b41](https://github.com/naoki51931/zero-agent/commit/067dfbc9f23c11c54eeefa330ce8252825029b41)|同一|[51908437325](https://github.com/naoki51931/zero-agent/actions/runs/51908437325)
[#287](https://github.com/naoki51931/zero-agent/pull/287)|[458690361e6cdfe671a8d3e7a156f7a9e07fc00d](https://github.com/naoki51931/zero-agent/commit/458690361e6cdfe671a8d3e7a156f7a9e07fc00d)|同一|[51914631511](https://github.com/naoki51931/zero-agent/actions/runs/51914631511)

## 15組の差分

[ペア集計](PAIRS15.csv) ／ [非Markdown全258ハンクの旧新行・宣言・抜粋・固定リンク](HUNKS.csv)。6本とも同じmain基点。GitHubの各PR差分は順に19、24、10、23、47、21ファイル。既存app配下28パスで基点blob接頭辞とハンク旧行を照合。各組の共通MarkdownはルートのREADME・AGENTS・BUG_TRACKERの3本。全ファイル数は共通非mdに3を足す。

「文脈」は旧側の文脈込み区間が交差するハンク組数。「行」は双方が削除・置換した旧行の積集合。「位置」は追加行の直前に消費した旧行番号の積集合で、置換も含む。行と位置は加算しない。7組で旧行が重なり、組別延べ77行。0行でもAPIや副作用の競合は残る。自動結合可否は未判定。ハンク表の外側宣言は旧側直近の字下げ0〜4の宣言、新側候補は追加行の字句抽出。関数境界は固定リンクで確認する。

組|共通非md|文脈|行 / 位置|ファイル〔旧行／追加位置〕|意味とレビュー案
---|---:|---:|---:|---|---
288×289|2|2|0 / 0|ChromeAssistService 〔—／—〕<br>XAccessibilityCollector 〔—／—〕|親カードの継承判定。isCardで親を遮断してからownerDigestを作る。混在URLの本文と画像を同時に拒否
288×290|2|2|2 / 1|ChromeAssistService 〔506／506〕<br>XAccessibilityCollector 〔53／—〕|xCollectVerifiedを廃止する側にUnavailable捕捉を移し、親探索で無効カードを飛ばさない
288×291|1|0|0 / 0|ChromeAssistService 〔—／—〕|X保存停止とSeaArt認証待ちを別jobで管理。別アプリへの遷移で収集を失効
288×292|1|0|0 / 0|ChromeAssistService 〔—／—〕|投稿保存保留なら後続の画像判定POSTを起動しない。投稿URL検証から送信同意を推定しない
288×294|1|0|0 / 0|ChromeAssistService 〔—／—〕|投稿JSONと設定復元は別ストア。復元保留中の新規調査と後着保存を止め、既存投稿を消さない
289×290|2|8|19 / 5|ChromeAssistService 〔269,271,280,305,401,483,486–487,491,497,499／269,401,497〕<br>XAccessibilityCollector 〔46,55–58,63,66–67／63,67〕|captureResearchEvidenceの引数・戻りとFrame生成、Anchorの所有証拠、破棄URIが競合。SurfaceとBatchの二重照合
289×291|1|0|0 / 0|ChromeAssistService 〔—／—〕|Xのevent失効と認証待機の通知を両方維持。Chromeへ移動したらX画像は採用しない
289×292|1|2|1 / 1|ChromeAssistService 〔1325／1325〕|onInterruptを一つにしてxCaptures.changedと提案失効を両方実施。判定中の旧URI送信を止める
289×294|1|4|1 / 0|ChromeAssistService 〔279／—〕|撮影callbackでcontinuation・batch・operationsBlockedを併用。遅延URIを再利用しない
290×291|1|0|0 / 0|ChromeAssistService 〔—／—〕|別窓・認証の判定を混用せずServiceで入口を分離。認証木をX結果として読まない
290×292|1|1|0 / 0|ChromeAssistService 〔—／—〕|面確定後に画像判定へ渡す前にSurfaceと送信同意を再照合。ページ進行をAPI結果で代用しない
290×294|1|11|2 / 0|ChromeAssistService 〔474,559／—〕|待機の前後、スクロール直前、画像判定直前にも復元保留を再確認し旧面を破棄
291×292|2|1|0 / 0|ChromeAssistService 〔—／—〕<br>LocalSettings 〔—／—〕|SeaArtRunの停止記録をputBatchで巻き戻さない。認証画面・保留中の画像POST禁止
291×294|4|4|1 / 3|CharacterDraftActivity 〔215／190,215〕<br>ChromeAssistService 〔—／—〕<br>LocalSettings 〔—／—〕<br>SeaArtAndroidFlow 〔—／41〕|CharacterDraftActivityで再開と開始を分離。advanceで停止と期限処理を先行。unknown・DL予約を保持
292×294|10|32|51 / 23|BrowserAgent 〔16／—〕<br>CharacterDraftStore 〔88／—〕<br>ChromeAssistService 〔547–548,663,1026,1032,1036,1094／524,532,540,548,663,1036,1094〕<br>LocalSettings 〔—／—〕<br>MainActivity 〔78–86,189,220,225,237–239,297–299,309–310,318,325,331,334–336,351–354,359,377,396,403,422,427／86,189,299,318,325,331,336,354,359,377,403,422,427〕<br>OkHttpOpenRouterActionTransport 〔—／—〕<br>ResearchVisionReviewer 〔85／—〕<br>SettingsBackup 〔59–60／60〕<br>XResearchResultsActivity 〔123–124／114,124〕<br>OpenRouterClient 〔15／—〕|PlanRequestsと復元の世代、putBatchとsaveChanges、全HTTP入口のguard、GET引数・料金表示を一本化

## 維持・置換・見送りの単位

PR|維持する関数・試験|置換する呼出|未採用・保留
---|---|---|---
288|XPostRecordEvidence.isCard / fromCard / parseStatus、PostArrayReader.rows、PopularPostMemory.merge / persist。X07UrlTest、PopularPostMemoryTest|ChromeAssistService 506の例外処理を #290 の saveVerified(after.records) に移す。所属未確定でも子カード境界で親継承を切る|読込失敗を空配列にする経路、自動追出し、形式不正の自動修復
289|XCaptureGate.begin / Batch.receive・reserve・published・record、XImageAssociationGuard.associate、XLocalImageAssociations.record。XCaptureGateTest、XImageAssociationGuardTest|旧walkの所有証拠を #290 の木から作る。captureResearchEvidence を1経路にし、onInterrupt は #292 の提案破棄も行う|撮影失敗後の次面、古いURIの再利用、未確認出力の再削除
290|XResultTree.read、readTree / observe / scrollPage / scroll、XScrollProgress.awaitNext、xSubmitSearch。XResultTreeTest、XScrollProgressTest|collectVerified(root) と collectImageAnchors(root) の別走査を同一SurfaceのResultsへ移す。旧xImageFrameの呼出元も更新|無効な子を飛び越す親探索、単一hash以外の黙殺、結果欄の一律拒否、未確定URIの件数加算
291|SeaArtAuthGate、advance内ownerConfirmed / unchanged / unlocked、SeaArtRun.stop / expire。SeaArtAuthGateTest、本人証拠あり・なし両方|CharacterDraftActivityの開始・中止、ChromeAssistの再接続とイベントを同じ期限・jobで検査。停止は #294 の永続書込を経由|ログアウト表示だけの本人推定、期限更新、blankから再生成
292|PublicCatalogTest、PlanRequestsTest、GoalEvidenceTest、OpenRouterActionGatewayTest、OpenRouterGoalVerifierTest、T04Test、UsageJournalTest。StrictJson、GoalDecision、UsageJournal|全POSTの共通transportと公開GETの両方に #294 のguardを適用。putBatchを設定世代管理に置換|起動時GET・認証付き一覧取得、旧booleanの暗黙成功、model欠落・別名の容認、費用不明時の追送
294|BackupV1、SettingsEnvelopeWriter、SettingsBackup.export / restore、RestoreGate.commit / permitsWrite、withRestoreGuard。BackupV1Test、BackupRoundTripTest、mainのSettingsEnvelopeWriterTest|MainActivityの復元と企画の排他を統一。通信先ごとに増えたOkHttpClientを #292 の2入口へ集約|再起動でunknown解除、既存停止記録の消去、保護対象と停止票の混在書込、旧fetchModels(requestedKey)の復活

### X の関数境界

1. 確定した窓・語・見出しをSurfaceとして固定。#290 の結果欄例外は既知ID、標準EditText、未フォーカスの一意な葉、同じ語、root直下の唯一の結果見出しとの隣接などを満たす場合だけ。結果欄と配下を本文・画像・操作対象から除外。入力前の正当な未フォーカス欄はタップ候補に残し、入力直前に再観測してfocusを要求する。
2. #288 と #289 は同じcollectorでも旧53行と46、55–58、63、66–67行で別変更。#290 の cards に成功したレコードだけを入れると不正な子を飛び越す。カード境界と判定結果を別に持ち、#288 の混在URL拒否を先に適用。#289 の ownerVerified と一時ownerDigestを明示し、4引数Anchorの既定値に頼らない。複数媒体候補も重複・重なり・32件上限に含める。いいね変動だけで所有を失効させない。
3. #289 のJobとBatchを #290 のSurface・投稿集合に固定。撮影受付→URI予約→公開→記録直前に中断・世代・復元状態・同一面を再確認。画面不一致を一度観測したら元に戻っても失効。中断ではxCaptures.changedとrunToken更新、提案・承認ボタンの失効を両立。失敗時はスクロールや画像送信を止める。投稿記録と画像書込は別で片側成功を全成功にしない。
4. #288 は8 MiB・500件が上限。500件で既存更新と新規追加を分ける。501件目、FORMAT異常（UTF-8、6項目、型・URL不整合）、競合、読取・書込エラーで既存バイトを保持し未完了表示。#289 の同一captureで生じた実成果物への帰属はJob・URI一致だけでは証明できない。孤立出力の存在も別に計測する。

### SeaArt の停止を優先

#291 と #294 は CharacterDraftActivity 215行の中止処理、190行後の開始処理、SeaArtAndroidFlow 41行後の処理順が焦点。復元不明と生成・DL結果不明を別に保持。開始は両方と進行中・認証待ち・download_requestedを拒否。中止時は既存 *_unknown をそのまま残す。待機中は元のstepを見て、DL要求済みならdownload_result_unknown、生成後の未確定状態ならgeneration_result_unknownを記録。停止・期限切れ・予約の記録は許し、永続化失敗を解除扱いにしない。

advanceでは停止・失効・元の15分期限を先に判定。#294 のawaiting_download、awaiting_download_detail、awaiting_image_download_menu例外は観測と停止記録に用途を限定する案。設定不明時の新規作用は保留。#291 はSeaArtOwnerEvidenceの供給元が現APKにないため自動復帰停止。本人・job・時刻・同一窓・解除状態の独立証拠と再照合が必要。URL折畳み、hint欠落、別アカウントは手動引継ぎ候補。#249 の他job4枚は認証成功でも解消しない。

### #292 と #294 の通信・設定

入口|維持する経路|両立条件
---|---|---
公開一覧GET|MainActivityの明示操作→CatalogLoader.click→fetchModels()→PublicCatalog.fetch→catalogClient|起動・復帰時0、Bearerなし、SingleGet、15秒・展開後4 MiB、redirect・再試行なし。withRestoreGuardを追加。旧キー引数と自動loadModelsを戻さない
企画・更新POST|submitPlan→PlanRequests.start→OpenRouterClient.createPlan→requestCompletion|PLANとUPDATEを別記。旧案・題名・回答を一括保護し、取消・編集・復元後の逆順応答を破棄
提案・達成POST|BrowserAgent.suggest / verifyGoalDecision→OpenRouterActionGateway.complete / OpenRouterGoalVerifier.decision|ACTIONとGOALを別記。画面引用と三状態を検査。判定不明から提案しない。形式上正しいfalseの意味的誤りは識別不能
画像POST|GuidedBrowser→BrowserAgent.analyzeScreenshot。MainActivity・ChromeAssistService・XResearchResultsActivity→ResearchVisionReviewer.reviewVerdict / review / extractLikes→request|IMAGE・REVIEW・LIKESを別記。画像初期OFF、許可・撮影世代・対象URIを各送信直前に再検査。停止後の次画像も禁止
キャラ案POST|CharacterDraftActivity→CharacterDraftPlanner.select→requestCompletion|DRAFTとして単発。設定と下書きの世代不一致なら適用しない

- POSTはOkHttpOpenRouterActionTransportに集約。withRestoreGuardのapplicationとnetwork両方で送信前・応答後に停止判定し、遮断時はresponseを閉じる。単発送信、20秒、192000 bytes、UTF-8単一JSON、選択model完全一致、choices 1件とstopを維持。送信済みは取り消せない。最終検査直後の競合は残る。
- MainActivity 78–86周辺の状態、189以降の復元・企画・一覧の世代を統一。startBackup時にscreenValuesとrevisionを固定。復元・設定変更・停止でcancelPlanと一覧取消、旧画像・提案を失効。stillCurrent、PlanInput.matches、ジョブと設定世代をUI反映・履歴・保存直前にも確認。#292 のputBatchは直接applyで #294 の保護を迂回し得る。通常変更はsaveChanges、復元はsnapshot→restore(expected, patch)の単一commit。拒否時に成功表示しない。9キー以外の停止・予約はputAllDurablyで維持する。
- UsageJournal.start / finish は要求ごとに一回。settingsChangedで旧ticketを退役させ、遅延応答の費用は旧要求として扱い、新設定に付け替えない。送信数、取消、応答採否、サービス申告額、独立した実請求を分ける。単位欠落を0円にしない。実際の予算強制、日次累計、プロセス終了後の履歴は未証明。将来は承認された通貨・単価・トークン・1回/累計上限を送信前に予約し、事業者側の独立明細と照合。不明なら停止。今回の許可額は0円。

## 旧集計から動く部分

- 旧表の対象は #107–292 の186本。差分レビューに #294 を1本追加し参照対象は187本。#293 自身を除外。旧対象9本が更新、#285–287 は同一。未照合の残り174本は旧表のまま。主6本は手動成功6/6。更新9本中8本成功、#270 は記録なし。手動成功の旧63本のうち #270 を外し、#294 を別に加えると差分反映後も63本。旧版と新版のrunを累積しない。
- a は旧証拠を含めると96。旧代表・比較を維持し今回確認分のSHAだけを置換すると **95件**。E08 は比較PRなし、#270 の87e0062→9cf6f40で [旧Build](https://github.com/naoki51931/zero-agent/actions/runs/51750175259) を現HEADへ転用できない。残りは[旧ID表](IDS96.csv)からE08を除いた集合。未照合分を含む差分試算。
- b の旧67は再認定せず、加算0。S06 #249、X07 #288、X11 #289 は既計上。#289 のD08、#290 のX03/X09、#292 のU09、#294 のD02/D03/D04/D10も重複。E08/L12は反例・試験専用、T09は仕様、T01/T02/T04は実環境不足、L09は実料金上限不足、A06/T07は実再起動不足。#294 をD10の統合済み #237 に置き換えない。
- main不変でcの旧41に追加0。dは完了確認0、eは96未完了。旧分類29/43/20/4/0の再分類なし。旧PRの採用区分へ #294 を自動加算しない。現行判断は上記の関数単位。旧58件の再現根拠も増えていない。

## 5段階の審査順

独立CI列は上表の既存Buildだけを参照。模擬列はCI外の切出し・合成・ローカル報告を含む。旧正常と負例は母集団別に維持し、行間の加算はしない。将来列は未実施。各段階で本人が対象差分と試験を承認後にのみ別途着手。承認前は旧経路を変更しない。

順・範囲|独立CI|模擬で残す正常・負例と合格条件|将来の実機確認・見送り条件
---|---|---|---
1 投稿保存単体|#288 1本|正常カード16維持、異常67の誤採用43→0。保存正常2維持、不整合12の元ファイル変更12→0、不正リンク5→0。500件境界とFORMAT保留|実ストレージの容量不足・強制終了・既存異形式で消失0を要求。旧データを救出できない場合は書込停止
2 読取と撮影|#290・289 各1本、#288再利用|#290 既存52一致、欄付き正常9の誤停止9→0、初面負例20の誤採用10→0、途中変更10でURI8破棄、禁止getter440→0。#289 の44条件は正常8で9記録、負例等33の余分採用20→0、限界3は未通知ABA・同観測画素差各1採用、正当かもしれない持越し1保留|実Xの別窓・遅延・同画面差替えと保存URIを照合。未帰属の同一capture成果物は公開せず、画像部分は見送り。読取比較までに限定
3 バックアップと停止保護|#294 1本|ローカルJVM16。旧暗号文8/8、比較18で今回保存・読込各9、値変質0。旧22とcaller7を別確認。false/throwで設定書込36→0、混在2→0、停止・予約4→4、合成通信到達12→0、遅延返却2→0|実SAF、強制終了と別PID復元。現状は実プロセス再起動でunknownフラグ消失。実測なし。保存のみ先行候補。再起動後に保留を復元できるまで復元・AI再開は見送り
4 通信共通化|#292 1本、#294の保護が先行|GET40で正常6維持、自動3→0、認証35→0。企画101で正常9、失敗時本文置換0。判定133で正常6、保留127の追送2→0。旧177の正常20→15、旧boolean形式5保留、新引用別5成功。料金180で追加POST0、正額10・ゼロ10・不明160|実モデル権限・同意・予算強制を先に確認。旧形式5件への説明・手動移行がない場合はUI切替を延期。実請求上限を保証できなければ通信禁止
5 認証・生成|#291・249 各1本、#294の停止保護が先行|#291 旧62は仮の本人証拠あり62一致、供給なし53一致（正常7と復帰後2が待機）、別途保留7/7。追加46の一致28→46、誤復帰12/33→0。#249 各125、別枠正常30セット120保存、unknown再送0。それでも生成中後の他job4枚は両版詳細4・DL4・誤保存4|本人のChromeで復帰先・認証・ロックを確認。独立したサービスjobから媒体4IDと各保存結果が結べず、別job誤保存0を満たさないため生成・DL接続を見送る

不合格なら当該入口をOFF、既存ファイル・停止票・送信済み記録を保存して直前の単独合格範囲まで戻す。旧版の起動時GETやunknown再送は復活させない。実コード統合・#285–287結合・cherry-pick・main merge・close・追加CI・署名公開は未承認。実機、本人認証、キー、送信内容、実サービス、費用は別の明示承認を要する。

### 旧反例と比較基盤

- #270 は製品変更のない追補。従来46合格と別枠42を分ける。正常24→10、別欄12→4。追加59では元欄20・別欄14・提供元拒否2・事前停止23。4例を含むため14に足さない。入力全面停止案は別欄0でも正常0で不採用。
- #271 は製品未接続。OnceSearchTest 10、旧23でSET_TEXT 15→0。追加84は正常12維持、拒否対象72中70停止。観測と世代を維持して配送先だけ変えると自動・手動各1、計2件誤配送。値の本人承認と欄の所有証拠は別に必要。
- #284 は原48を正逆各100回で9,600、追加32各1回で計9,632比較（正常809・保留8,823）のJUnit仕様。80は条件の種類。個別XML実測未取得、厳密隔離版実行0。#285 偽所有者・#286 一root走査・#287 停止競合は各独立のまま。本人承認まで接続・結合に着手しない。

### 次に独立で改善する3件

1. **D10/T07**　復元commit前後の中断点ごとに、別プロセスで不明状態と既存停止票を読み戻す試験案を作る。正常復元と保護状態の取り違え0が条件。設定・通信・SeaArtに波及するため最優先。
2. **E08/L12**　欄の所有世代と値の許可を別々に失効させる負例を固定。正常24維持、別欄4・追加群14・同観測2を各群で0にできない経路は自動fill保留。
3. **S06/T03**　生成受付と独立job ID、媒体4ID、4保存先を対応付ける試験表を作る。正常120維持、他job誤保存4→0、unknown再送0が条件。供給できない場合は自動確定を見送る。
