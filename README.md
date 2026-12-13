# Zero Agent 2.0

Android上でXの調査とSeaArtの画像生成を支援するAI操作アプリ。通常利用にPCやADBの常時接続は不要。既存のAccessibilityServiceとOpenRouter連携を活用し、全面的な作り直しではなく実際の操作成功率を改善する。

## 現在の構成
- Kotlin / Jetpack Compose、Android 8.0以上（minSdk 26）、compileSdk / targetSdk 35、Java 17。
- アプリID: com.zeroagent.app。
- ChromeAssistService: Chrome・Xの画面認識、操作、X調査、連続AI操作。
- BrowserAgent: OpenRouterによる操作提案、目標達成判定、画像解析。
- SeaArtAndroidFlow: 創作画面、モデル・LoRA、プロンプト、生成、ダウンロードの状態管理。
- LocalSettingsと既存の端末内記憶・診断ログを利用する。新規DBへの移行は必須としない。

## 機能と検証状況（2026-12-13）
| 機能 | ソースの状態 | 動作確認 |
|---|---|---|
| AI連続操作 | 最大50操作、復旧最大3回、試行履歴をAIに提示 | 未検証 |
| X調査 | 検索画面・入力の最大3回試行、検索確定、画面収集、任意のAI画像判定 | 未検証 |
| SeaArt認証 | 認証画面で待機、手動ログイン後に画面表示から再開 | 未検証 |
| SeaArtモデル選択 | 詳細ページから戻った後に指定モデルを再確認 | 未検証 |
| SeaArt生成・保存 | プロンプト確認、生成候補の絞り込み、画像詳細・ダウンロード処理 | 未検証 |
| Android CI | APKビルドとエミュレーター起動確認のワークフローあり | 合格未確認 |

## 利用方法
1. [Releases](https://github.com/naoki51931/zero-agent/releases) からAPKを取得し、Androidにインストールする。最新版の公開成功はActionsで確認する。
2. Zero AgentのアクセシビリティサービスをAndroid設定で有効にする。
3. AI機能を使う場合はOpenRouterのAPIキーと利用可能なモデルを設定する。Claude Opus 5.5は希望モデルであり、実際の提供ID・画像対応・通信成功は未確認。
4. X調査はX公式アプリを前面に開き、検索語を指定して開始する。検索結果・画像の取得状況は診断ログで確認する。
5. SeaArtはChromeで利用する。認証が必要なら本人がログインし、認証済み画面を検出できれば自動再開する。モデル、LoRA、プロンプトを確認して生成・保存へ進む。

## 操作方針
既存の確定的な操作を優先し、汎用AI操作は画面の候補を観測してclick/fill/noneを提案する。操作後の画面変化と目標達成は区別する。汎用AIの復旧はX・SeaArt専用フローに全面統合されていない。認証・CAPTCHAの回避、無確認の投稿・DM・購入は禁止。生成の結果が不明な場合は重複消費を避ける。画像のクラウド解析は明示的な設定に従い、認証情報を送信しない。

## ビルド・テスト
Java 17、Gradle 8.9、Android SDK 35を使用する。
```sh
gradle :app:assembleDebug
```
- .github/workflows/android.yml: APKビルド、署名設定が揃った場合のリリース。
- .github/workflows/emulator-test.yml: API 35エミュレーターで scripts/emulator-smoke.sh を実行。APK起動、AccessibilityService設定、UIダンプ、スクリーンショット、logcatを確認・保存する。新しいコミットを優先する。
- 現在のsmoke testはX・SeaArtのE2E試験ではない。

## 残作業（優先順）
1. 最新CIのビルド・エミュレーター成功確認とエラー修正。
2. X検索・収集、SeaArt認証待機・再開、生成・保存の模擬E2E試験を追加。
3. 実機または認証済み環境で上記3機能を検証。画像が今回の生成結果であること、保存成功、重複生成なしを確認。
4. 専用フローの停止箇所に限定してOpenRouterによる復旧を導入し、Opusの実通信、操作上限、キャンセル、通信失敗時の動作を検証。
5. 実測結果に基づきUI・ログ・操作記憶を改善する。

汎用スケジューラー、新規DB、DNMS連携、大規模なインターフェース分割は現時点の2.0必須範囲から外す。必要性が確認された場合に別途検討する。

開発規則: [AGENTS.md](AGENTS.md)。
