# D06 保存先と操作への影響

基準は main 33a5be554fe5550067cf6104e6a4501e98116140（Android Build #334 成功）。app/src/main のファイル出力、設定、ログの書込先と参照元を調べた。

- ChromeAssistService.kt の rememberOutcome は agent_experience_v1/history に直近79件と新規1件を保存。experienceHints が同じ目的の最大8件を提案入力に使う（1021行）。満杯で追記を止めると新しい経験が反映されない。
- EpisodeMemory.record は直近200件。GuidedBrowser が recall で利用する。上記履歴ともに経過時間による失効なし。GuidedBrowser の autoLog は remember による画面表示。ZeroAgentSmoke は接続確認用の Logcat 出力。
- seaartActionLog は SeaArt 専用。SeaArtAndroidFlow と ChromeAssistService の主な追記は末尾12000文字。CharacterDraftActivity には開始時の初期化、失敗時の別追記、手動クリアがある。共通バイト制限・期限なし。4枚固定を維持。
- XResearchLog.kt（14–48行）はイベント80文字、詳細240文字、インスタンスごとに最新600件。内部 x_research_latest.jsonl と共有 Downloads/ZeroAgent のセッションファイルに毎回同じ内容を再出力する。内部は既存ファイルを読み戻さない。バイト上限、共有側の全セッション合計制限、期限処理はこのクラスにない。内部だけを止めると両者が不一致になる。共有出力失敗は初期化時なら ChromeAssistService.startXResearch が開始前に return し、その直後の record（375行）には同じ catch がない。

独立した対象がないため本体変更なし。容量超過を例外で通知する案はX調査を止め得る。将来は対象と所有範囲を確定し、満杯時に記録を欠いてもよいか、保存失敗と操作結果をどう分けるかを先に決める。

## 単独JVM再現

リポジトリ直下で Kotlin 2.0.21、Java 21、org.json:json:20240303 の jar を JSON_JAR に指定して実行。Android用ソースセットには含めない。

```sh
out=$(mktemp -d)
kotlinc -jvm-target 17 -cp "$JSON_JAR" scripts/d06/*.kt app/src/main/java/com/zeroagent/app/XResearchLog.kt -d "$out/probe.jar"
kotlin -cp "$out/probe.jar:$JSON_JAR" ProbeKt
```

実行結果（K2JVMCompiler と java で実行）。初期化を含む599、600、601件で599、600、600行、462207、462980、463694バイト。時刻や文字でサイズは変わる。601件目も記録でき、初期化行は消えた。内部と共有の合成出力は一致し、別の古い合成ファイルは不変。期限の有無はコードでも確認した。

親が通常ファイルの場合に合成パスの読書きが失敗することを確認。内部書込失敗後も共有出力は継続。内部読込は本体に存在せず、読込失敗は試験側のみ。共有出力が初回 null、途中 IOException の場合はいずれも例外が伝播した。Android API は代替実装。実 MediaStore、空き容量枯渇、UI、実機、上限到達後の操作全体の無影響は未検証。Gradle の通常CIではこの単独試験は走らない。
