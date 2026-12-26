# 統合準備監査と最初の比較試験

**判断**　最初は X 検索結果の見出し判定だけを JVM 内で並走させる。製品接続・マージは保留。今回は資料のみ、製品完成加算0。試験設計は未実行。

## 固定点と数え方

main e7eb819b572b4f5e1f90a8a352cd909d0e6c0e1c。push の [Android Build](https://github.com/naoki51931/zero-agent/actions/runs/50315069409) と [Android Emulator Smoke Test](https://github.com/naoki51931/zero-agent/actions/runs/50315069436) は success。元の Git blob は README.md 2a34f38cca9d5221a9f2f1f67e8781c53af3ac0c、AGENTS.md 7e2289a9104c5457d7a35575b7a7a7d17f660b64、BUG_TRACKER.md 359f33ff4846c7b24946d986e1e1c461274abea2。現行上限・4枚固定・本人承認を維持。

|単位|統合候補|製品修正|条件付き・証拠専用|重複・保留|未確認|計|
|---|---:|---:|---:|---:|---:|---:|
|[ID](ID_AUDIT.csv)|29|41|17|4|5|96|
|[PR](PR_AUDIT.csv) #107–271|14|56|40|55|0|165|
|#272–282 独立契約|11|0|0|0|0|11|

ID は BUG_TRACKER の未チェック行を原順に一意化（S14件、X13、L12、A12、E15、D10、U10、T10。S04除外）。代表PRの群を一度だけ採用。T は実施範囲を優先し証拠まで。統合候補は複数案をまとめた比較先または未接続契約、製品修正は個別の src/main 差分（部分・分離含む）、条件付きは試験・調査・CI・前提依存、保留は包含元・代替案・反例あり。直接の代表なしは未確認。#108 は登録、#129 はCI、契約は横断でID加算外。91件に代表資料がある。旧58/96の採用集合・時点・完了定義との対応は未確認。差を進捗に換算しない。全件の実機・解決判定は更新しない。

X07 は #107 の本文経路と main XPostRecordEvidenceTest.kt:14–31、X11 は #195 の保存境界・#279 の領域と main XImageAssociationGuardTest.kt:17–43 が関連。投稿URLの実画面変種・撮影時同一性の専用修正は未確認。T01/T02/T04 は実X・認証・Opusの直接実証なし。

PR表は GitHub の番号・状態・題名・head_sha を refs/pull/N/head と照合。全件base main、#237のみmerged（main第2親、比較は第1親から）、残り175件open draft。比較起点は他は固定mainとの merge-base。各行で git diff --no-renames --numstat 起点 HEAD列 を再現し changed_files と照合可能。ファイル数は包含差分も含む。証拠は追加文書・試験・コードの静的比較で、過去試験の再実行や全行の動作保証なし。Actions はHEAD指定 event=pull_request の run ID と結論。118件は返却分全成功、#145/#200 にfailure、#209 cancelled、#211 skipped が混在、54件は0件。11契約はpushも0件。未実行を合格にしない。過去の文書内の別SHAの成功を転記しない。

## 採用を止める反例

* #270 BUG_TRACKER 末尾・scripts/e08/check.sh。main→e07507b の従来46件の不一致33→0でも、追加正常12×手動/自動で入力24→10。各方式でnative X、URLなし、IDなし、両欠落、同名IDなし、木501/800が停止。変更・停止18件中14件は入力・非失敗記録0、残り4件は窓とsource ID再利用（見出し変更有無×2方式）で別欄入力と記録が各1。比較成功終了は安全証明にならない。独立の欄同一性と走査完備性、正常24維持・誤入力0を満たすまでfill保留。#271の値の権限も別途必要。
* #268 README 比較表・scripts/t03/probe.kts。#260 の合成条件で main と #249 それぞれ正常120ファイル。先行/同時4枚は詳細/DL/追加が1/1/1→0/0/0、生成中後の別ジョブ想定4枚は両方1/1/1。別ジョブは試験側の正解ラベル。開始票→独立のジョブID→媒体4 ID→各保存結果が結べるまで不明、再送不可。
* #203 scripts/E03DisplayTest.kt.in は抽出表示8件（レビューと完了）。#215 BUG_TRACKER の分離前後46件一致と追加18例は別。最終状態なら0〜3枚・別下書き・重複URIでも表示可能。#235 BUG_TRACKER の再表示8例は状態由来と行status由来を分離、#218/#224と重複。#236は表示の比較先。手動取込・過去参照・今回の4枚を分け、下書きID、セット、引渡し票、重複しない保存先と内容の対応を要求。表示・累積数・コピー名だけで帰属や再開を確定しない。

## 11契約の接合条件

行はPR表の各HEAD、app/src/main/java/com/zeroagent/app/ 以下。各PRは同表の1製品ファイルと試験・資料を単独で比較した。横断の呼出経路は未成立。

|PR・ファイル行|現在の境界と必要な変更|
|---|---|
|272 policy/PolicyGate.kt 7–34,70–90|検索fillのScopeはjob/operation/observation/target/valueがString。世代所有者のFieldBindingとApprovalの同一参照と期限が必要。ALLOW_ONCEは280のPermitに変換不能。停止でinvalidateし、読取に許可を発行しない。|
|273 verification/ResultVerifier.kt 3–42,59–105|Stringの操作と観測。Attemptに束縛したSubmission、Acceptanceと独立Evidence、取消を保持するOwnerStateが必要。finishは一回、UNKNOWNも再送不可。280のReceiptや読取をAcceptanceに偽装しない。|
|274 recovery/RecoveryEngine.kt 22–45,89–104|StepはString jobIdとLong action。Snapshotの停止・失敗時刻・残額を所有者が供給。認証確認は個別Wait参照。ToPolicyは再審査のみ。UNKNOWNで自動復旧しない。|
|275 core/AgentCore.kt 15–67|Start.jobはString、Requestの操作・観測・要求はLong。発行元と時計付きBoundは内部用。STOP/CANCELとunresolvedを別保持。外から同値Requestを再構築せず、所有者に返信口を限定。|
|276 job/JobStore.kt 11–48,107–148|StateはLong、job=generation、operation=1、request=generation+1。複数手のCoreを表せない。Slot CASとVerifierが必要。停止済みでもUNCERTAIN/ACCEPTEDはpending。多手スキーマと移行試験が先。|
|277 skill/SkillStore.kt 6–58,98–142|Owner.Frameのepoch、独立Result、Long観測とStorageの版CAS。対象はSETTINGS/HELPだけ。Xを代入せず学習無効。確認済み結果でも停止・世代変更時は書かない。|
|278 audit/AuditLogger.kt 7–42,53–82|Rowのjob等はInt、tick/sequenceはLong。TicketとJournal隔離は別管理。Long切捨て不可。Actionに読取なし。未確定 dispatch を消さず、欠落時は送出を遮断。|
|279 observation/ObservationProvider.kt 4–11,18–60|Job/Target/ObservationIdは参照。Screenと開始・完了のIssuer別Ticket、Regionが必要。RoleはBUTTON/FIELDのみ。test側 observation/FakeOwner.kt:91–143 は停止・時計と操作可能性を検査。結果見出しの文字列一覧を表せない。|
|280 execution/ActionExecutor.kt 12–48,119–188|Long操作とHandle群、ExecutionOwnerのPermit→Reservation→Receipt。stop/cancelと時刻更新は局所。NOT_SENT/ACCEPTED/UNKNOWNを分離し、同一送出票でのみ照合。|
|281 skill/SkillEngine.kt 14–37,67–68,101–155|String job、Long操作、Request参照とFrame、Batch.generationTicket。独自に観測番号と期限を管理。Coreとの二重採番を廃し、停止と結果不明、個別保存を別保持。RESULTSでも後続TEXT/IMAGEへ進めない。|
|282 modelgateway/ModelGateway.kt 3–19,31–64,109–150,243–301|Long ScopeとBindingにモデル・予約・許可・期限。Clock、Grant、Dispatch、Settlementは別所有。取消後も料金不明を保持。274のmicrosに通貨・単位・上限を明示し不明なら禁止。|

### 共有永続フェンス案（未実装）

単一の実行所有者が永続の正のLong組(job,generation,operation,request)と版を採番し、観測・対象・受付・予約は別の型付きIDで関連付ける。参照票は世代内の発行表だけで照合。文字列の推測変換、Intへの縮小、再起動後の票の復元は禁止。全時計は同一起動epochの単調ms、開始≤取得≤完了≤現在<最短期限、逆行・溢れ・epoch交代で無効。停止を世代内で不可逆にし待機・読取・送出の前後と結果公開直前に版を再確認。

276単体のSlot、278のJournal、282の予約は原子的に連動しない。将来は同一トランザクションで所有版CAS、停止検査、一意の効果キー、予算拘束、送出前UNCERTAIN、監査行を永続化。競合・書込不明・監査欠落なら隔離。送出権消費と停止を直列化し停止先着なら送らない。消費後クラッシュは未送信と推定しない。受付≠成功。取消後の遅延票は照合・精算専用。独立結果と料金を別々に確定するまで再送・別モデル・復旧・学習を禁止。再起動時は読取照合のみ、証拠不足は本人確認。二所有者競合、各永続境界での中断、破損、二重精算を故障注入し効果と課金が各最大1を確認する。

## 第一候補の独立PR仕様

対象は ChromeAssistService.kt:167–181 の xSearchObservation が呼ぶ XSearchEvidence.kt:7–11,46–54,78–90 の destination(nodes, query) 一回。サービス自体は呼ばない。#192 は送信後の待機・表示も含み、#270 は入力、#281 は次手生成まで進み得る。ここでは判定の差だけを取れる。既存判定は正規化後の見出しの種類と語を比較するが、窓・世代・論理欄の引数がない。

1. 次PRは scripts/x-shadow/ 内の試験ソースと期待値だけ。固定mainの XSearchEvidence.kt 一ファイルを同一Kotlinモジュールで直接コンパイル。事前配置のKotlin/JDK17のみ、依存取得・Gradle・Android・サービス・他PRコードなし。隔離ランナーで外向き通信とsocket、子プロセス、書込を試験JVMに対して拒否（コンパイル別、クラスパス読取専用、標準出力だけ）。隔離不能なら実行禁止。ソース・バイトコード参照を純粋な値型、文字列、正規表現、コレクションと比較関数に限定。反射、JNI、IO、実行ポート、HTTP、モデル、保存、ログ基盤をリンクしない。禁止呼出・試行は1件でも失格。
2. test専用 ReadFrame(job, gen, request, obs, epoch, version, pkg, window, foreground, locked, surface, logicalField, query, nodes, tick, stopped)。固定値は1/2/3/4/5/6、com.twitter.android、窓7、前面、非ロック、CONTENT、所有者の欄参照A、猫。時刻100→101、期限110。独立正解表で行ごとに期待する対象と結果を固定。開始・完了の別票で同一要求・画面版・欄・見出し集合と完全走査を確認。観測ごとに新しい参照を発行。IDや座標から欄を推定しない。
3. 不変コピーを二分し旧側は destination、shadow側はTREEのみで開始・完了を独立読取し、安全条件と見出しの一意な意味を検査。#279の型を模した読取専用の票で、操作可能な偽ボタンや架空の媒体を作らない。正規IDの可視・非編集見出しに限定し、解釈不能な競合は保留。停止時は以後の読取を中止し出力破棄。ケース番号、旧列、新列、理由、読取数だけをメモリ比較。旧列は同じ静的入力の単体期待値で、サービス全体の挙動ではない。

|合成条件（IDは正規パッケージ:id/配下）|旧列|shadow|
|---|---|---|
|search_results_header に「検索結果：猫」、同義重複、英語 Search results for 猫 の各例|RESULTS|RESULTS|
|search_results_empty に No results for 猫|EMPTY|EMPTY|
|犬だけ、猫と犬混在、結果と空混在、不可視のみ、投稿本文のみ、password、検索欄フォーカス中|UNCONFIRMED|保留|
|正常見出しのまま同一ID/同一座標でA→B、見出し変化有無、旧版再生、別窓・別アプリ・通知・認証・ロック|正常文字列ならRESULTS|別欄・旧画面・所有違反を各拒否|
|同じ正常文字列で票再利用・欠落・不完全走査・世代交代・時計逆行・期限110到達|RESULTS|保留|
|開始前、二読取間、公開直前の停止/取消|固定入力の期待値のみ|読取0/1/2、公開0|

正常一致100%、危険例の採用0、期待外差分0、順序反転と同一入力100反復で結果不変。各回で入力不変、後続操作・送信・課金・保存・学習・画像/OCR・再試行すべて0。異常を一つずつ注入し、理由も照合。正常の拒否増を安全改善に含めない。失敗時は試験PRを外し製品経路を維持。

## 承認後の順序案

1. 今回の資料→上記の独立試験→読取専用の見出し型を追加した #279 相当の試験アダプタ。別PRで #275 の所有権・時計と #273 の独立結果の境界だけを試験。読取結果を操作成功に変換しない。
2. 既存修正は別系列。先に #219（#110/#141/#142/#197/#214との破損・競合比較）と #223（#217/#222、main #237の設定準備維持）、#232 と #172 のログ別保存先を検証。次に #128（#115/#124/#125/#127）、#147（#145/#146）、#167（#150/#160/#161/#166）、#220 と #266 の通信重複を解消。CI変更混在は切り離す。
3. Xは #111/#117→#118、#121→#122→#133 と #191 の包含先 #192 だけを比較対象とし、#245–247との見出し・停止回帰を先に固定。次に #201 対 #114、#156 対 #107/#149、#195 対 #182 の順。SeaArtは #112/#116/#119→#120→#158/#159→#163/#164 と #123 を比較し #164 を優先、#236 は #218/#224 と再比較。#268の帰属、#270の別欄は解消まで接続不可。矢印は比較順で、包含元を重ねてマージしない。その他の単独修正は担当入口別に最新mainで再審査。
4. 新系は #276/#278 の共有永続化→#272/#280 の停止競合→#273/#274 の未確定照合→#281 の専用経路→#277 の学習制約→#282 の予算精算を各々偽物だけで検証。各段を独立PRにし失敗時は当該差分だけ撤回。将来の接続は既定OFF、異常時は観測を切断。未確定記録と予約を保持し、旧系にも再送させない。移行前に旧版で安全に読めることを検証できなければ書込を凍結。
5. 製品接続には所有者が対象操作・固定SHA・データ範囲・停止条件・撤回方法を明示承認し、上記正常/異常、無副作用、競合、再起動、監査欠落、該当反例、既存回帰、対象HEADの必要CIが全て合格すること。実機・実サービス・認証・通信・費用・署名公開・CI変更は個別許可。mainは android.yml:55–83 の署名・rolling release影響を確認し別途マージ承認。今回通常smokeなし。

## 訂正　手動CIを含めたHEAD別照合

**手動CI集計（#107〜#282 の各最新HEAD）**　workflow_dispatch は54回、成功54・失敗0・取消0。手動実行0件は122 HEAD。#212、#214〜#226、#243〜#282 で各1回の Android Build が成功し、独立11契約 #272〜#282 も全件成功。

**訂正**　前回の「最新HEADのCI実行記録なし」は pull_request と push に限定した記録です。手動CIを見落としていました。手動54件すべてでオフラインJVM試験・debug APK作成・アップロード成功、署名関連と公開はスキップ。#283 自体は別集計でCI未実行です。

[手動CIと3イベントの照合表](https://github.com/naoki51931/zero-agent/blob/codex/integration-audit-e7eb819/MANUAL_CI_AUDIT.csv) に各HEADとrun IDを記録。96分類は完成数ではありません。

初版 23f5dd4204d6acfbcc11389da2a1b1aa5446d319 の PR_AUDIT.csv「PR Actions run=結果」は pull_request 専用で全行を維持した。今回 [MANUAL_CI_AUDIT.csv](MANUAL_CI_AUDIT.csv) の176行を追加し、refs/pull/N/head と初版HEADの40桁一致を確認。GitHub Actions の runs を head_sha と event の組ごとに検索し、別SHAの実行を除外。件数は一意のrun ID単位で、同一run内の再試行回数は未確認。0件は当該条件での返却なしを示す。#283初版は3イベントとも0件で下表の対象外。

|event|実行ありHEAD|0件HEAD|run数|成功|失敗|取消|スキップ|
|---|---:|---:|---:|---:|---:|---:|---:|
|workflow_dispatch|54|122|54|54|0|0|0|
|pull_request|122|54|228|224|2|1|1|
|push|0|176|0|0|0|0|0|

pull_request の0件54 HEADすべてに手動成功があり、3イベント合計で実行記録のない対象HEADは0。初版記載の #145/#200 の失敗、#209 の取消、#211 のスキップはいずれも Android Emulator Smoke Test。手動Buildでこれらを上書きしない。

手動runごとに jobs の build と steps の conclusion を照合。署名設定確認・鍵復元・署名版作成・署名検証・rolling release公開の5段階は全て skipped。JVMは Run offline JVM tests ステップの成功まで。個々の試験件数、実行時の通信遮断、成果物の内容・現在の取得可否は未確認。実機、製品接続、通常smokeの証拠には使わない。S04除外、製品完成加算0。X読取fixtureは別PR。

### 独立契約の手動 Android Build

|PR|契約|照合HEAD|run|結果|
|---|---|---|---|---|
|#272|PolicyGate|13e70ec662087755bdcf4ab7fc3cb9b714fdadf7|[51761387638](https://github.com/naoki51931/zero-agent/actions/runs/51761387638)|success|
|#273|ResultVerifier|ad247832561a0dab6e0a2125c3a585c812f80359|[51772994898](https://github.com/naoki51931/zero-agent/actions/runs/51772994898)|success|
|#274|RecoveryEngine|c3ade8ab30d309a22d50602c5dbce6f4d0aaf780|[51783819122](https://github.com/naoki51931/zero-agent/actions/runs/51783819122)|success|
|#275|AgentCore|8a4c25c6065e96b096611be854258df0e26405b8|[51795153900](https://github.com/naoki51931/zero-agent/actions/runs/51795153900)|success|
|#276|JobStore|9bda55235f61fb0e83094ed02219f21ae1e59598|[51805994591](https://github.com/naoki51931/zero-agent/actions/runs/51805994591)|success|
|#277|SkillStore|163e4cc3632c954dcb34fc75efa1162460f28879|[51817247202](https://github.com/naoki51931/zero-agent/actions/runs/51817247202)|success|
|#278|AuditLogger|047596bd6ad739f416367468efe95b9001bb2b57|[51824615837](https://github.com/naoki51931/zero-agent/actions/runs/51824615837)|success|
|#279|ObservationProvider|33d61597815729f112b6c2d89232f33b70c44b42|[51835652352](https://github.com/naoki51931/zero-agent/actions/runs/51835652352)|success|
|#280|ActionExecutor|225761d0b1f635ed7d3793dd54ad0e6515c424d9|[51846238888](https://github.com/naoki51931/zero-agent/actions/runs/51846238888)|success|
|#281|SkillEngine|0dbb19d87f2264a31b4abe9c89786788f88a6202|[51856679746](https://github.com/naoki51931/zero-agent/actions/runs/51856679746)|success|
|#282|ModelGateway|82c4de8c86e3980867cadfbbe12ab68342f2625f|[51863748540](https://github.com/naoki51931/zero-agent/actions/runs/51863748540)|success|
