package com.zeroagent.app

import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zeroagent.app.openrouter.OpenRouterClient
import com.zeroagent.app.openrouter.OpenRouterModel
import com.zeroagent.app.wallet.WalletManager
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ZeroAgentApp(WalletManager(this), LocalSettings(this)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZeroAgentApp(wallet: WalletManager, settings: LocalSettings) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val openRouter = remember { OpenRouterClient() }
    val providers = listOf("OpenAI", "Gemini", "Claude", "Grok", "その他")
    val reasoningOptions = listOf("low", "medium", "high")
    var status by remember { mutableStateOf("READY") }
    var mode by remember { mutableStateOf(settings.get("mode", "HYBRID")) }
    var apiKey by remember { mutableStateOf(settings.get("apiKey", "")) }
    var provider by remember { mutableStateOf(settings.get("provider", "OpenAI")) }
    var providerMenu by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<OpenRouterModel>>(emptyList()) }
    var model by remember { mutableStateOf(settings.get("model", "")) }
    var modelMenu by remember { mutableStateOf(false) }
    var modelLoadMessage by remember { mutableStateOf("モデル一覧を読み込んでいます…") }
    var reasoning by remember { mutableStateOf(settings.get("reasoning", "high")) }
    var reasoningMenu by remember { mutableStateOf(false) }
    var objective by remember { mutableStateOf(settings.get("objective", "オリジナルコンテンツを企画し、必要な制作物と配布先を決め、各サービスで実行可能な行動計画を作る")) }
    var result by remember { mutableStateOf(settings.get("lastPlan", "")) }
    var planTitle by remember { mutableStateOf(settings.get("lastPlanTitle", "")) }
    var planExpanded by remember { mutableStateOf(false) }
    var followupAnswer by remember { mutableStateOf(settings.get("planFollowupDraft", "")) }
    var guideSteps by remember { mutableStateOf<List<String>>(emptyList()) }
    fun stepsFromPlan(plan: String): List<String> {
        val lines = plan.lines().map { it.trim() }
        val numbered = lines.filter { it.matches(Regex("^(?:[0-9]{1,2}[.．)、:]|[-•]\\s+|ステップ[0-9０-９]+).*")) }
            .map { it.replace(Regex("^[0-9]{1,2}[.．)、:]\\s*"), "").replace(Regex("^[-•]\\s*"), "") }
            .filter { it.length >= 8 && it != "---" }.take(12)
        return numbered.ifEmpty {
            lines.filter { it.length >= 12 && !it.startsWith("#") && it != "---" }.take(8)
        }.ifEmpty { listOf("目標を確認し、必要な情報を検索する") }
    }
    fun titleFromPlan(plan: String, goal: String): String {
        val candidate = plan.lines().map { it.trim().trimStart('#', ' ', '*') }
            .firstOrNull { it.isNotBlank() && !it.matches(Regex("^[0-9]+[.．)、].*")) }
            .orEmpty().ifBlank { goal }
        return candidate.replace(Regex("^[【「『]|[】」』]$"), "").take(45)
    }
    var guideMessage by remember { mutableStateOf("") }
    var browserOpen by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(wallet.getReceiveAddress() ?: "未作成") }
    var balance by remember { mutableLongStateOf(wallet.getBalanceSats()) }
    var backupPassword by remember { mutableStateOf("") }
    val unknownMessage = "設定の復元結果または保留票を確認できません。設定変更・復元・新規AI操作を停止しました。再起動しても自動解除されない場合があります。"
    val blocked by LocalSettings.restoreState.collectAsState()
    var backupMessage by remember { mutableStateOf(if (settings.restoreUnknown) unknownMessage else "") }
    var backupBusy by remember { mutableStateOf(false) }
    var cancelledRestore by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf(false) }
    fun screenValues() = mapOf(
        "apiKey" to apiKey, "objective" to objective, "model" to model,
        "provider" to provider, "reasoning" to reasoning, "mode" to mode,
        "lastPlan" to result, "lastPlanTitle" to planTitle, "planFollowupDraft" to followupAnswer
    )
    val saved = remember { mutableStateOf(screenValues()) }
    SideEffect {
        val now = screenValues()
        settings.saveChanges(now.filter { (key, value) -> saved.value[key] != value })
        saved.value = now
    }
    var pendingRevision by remember { mutableLongStateOf(-1L) }
    var pendingScreen by remember { mutableStateOf(emptyMap<String, String>()) }
    var pendingPassword by remember { mutableStateOf("") }
    fun startBackup() {
        backupBusy = true
        cancelledRestore = false
        backupMessage = ""
        pendingScreen = screenValues()
        pendingRevision = settings.revision()
        pendingPassword = backupPassword
    }
    fun finishBackup() {
        pendingRevision = -1L
        pendingScreen = emptyMap()
        pendingPassword = ""
        backupBusy = false
    }
    fun stillCurrent() = backupBusy && !cancelledRestore && !planning && pendingScreen == screenValues() &&
        pendingPassword == backupPassword && !settings.restoreUnknown
    val researchStore = remember { ResearchQueryStore(context) }
    var researchBackupMessage by remember { mutableStateOf("") }
    val evidenceStore = remember { ResearchEvidenceStore(context) }
    var evidenceMessage by remember { mutableStateOf("") }
    var archiveMessage by remember { mutableStateOf("") }
    val exportArchive = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            try {
                val images = ResearchArchive.export(context, uri)
                archiveMessage = "調査ZIPを保存しました（画像 $images 枚）。アンインストール前にファイルを確認してください"
            } catch (e: Exception) {
                archiveMessage = "調査ZIP保存失敗: " + (e.message ?: "不明なエラー")
            }
        }
    }
    val importArchive = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val (queries, records) = ResearchArchive.restore(context, uri)
                archiveMessage = "調査ZIPを復元しました（検索語 $queries 件、未検証証拠 $records 件）"
            } catch (e: Exception) {
                archiveMessage = "調査ZIP復元失敗: " + (e.message ?: "不明なエラー")
            }
        }
    }
    var autoVisionReview by remember { mutableStateOf(settings.get("autoVisionReview", "false") == "true") }
    var visionReviewStatus by remember { mutableStateOf("") }
    var visionQuery by remember { mutableStateOf("") }
    var visionReviewBusy by remember { mutableStateOf(false) }
    val chooseVisionScreenshot = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !visionReviewBusy && !backupBusy && !settings.restoreUnknown) {
            visionReviewBusy = true
            visionReviewStatus = "画像をAIで確認中（選択した画像はOpenRouterに送信されます）"
            scope.launch {
                try {
                    val request = screenValues()
                    val verdict = ResearchVisionReviewer(context).review(
                        apiKey, model, objective, visionQuery, uri.toString())
                    if (settings.restoreUnknown || request != screenValues()) return@launch
                    visionReviewStatus = "画面単位のAI参考判定（投稿の検証済み扱いにはしません）: " + verdict
                } catch (e: Exception) {
                    visionReviewStatus = "画像AI判定を中止しました"
                } finally { visionReviewBusy = false }
            }
        }
    }
    val exportEvidenceReview = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(evidenceStore.exportJson().toString(2).toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open destination")
                evidenceMessage = "未検証の調査証拠一覧を書き出しました（画像本体は含まれません）"
            } catch (e: Exception) {
                evidenceMessage = "証拠一覧の保存失敗: " + (e.message ?: "不明なエラー")
            }
        }
    }
    val exportResearch = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(researchStore.exportJson().toString(2).toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open destination")
                researchBackupMessage = "調査DBを保存しました。アンインストール前にファイルを確認してください"
            } catch (e: Exception) {
                researchBackupMessage = "調査DB保存失敗: " + (e.message ?: "不明なエラー")
            }
        }
    }
    val importResearch = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val data = context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = stream.readBytes()
                    require(bytes.size <= 5_000_000) { "Backup file is too large" }
                    org.json.JSONObject(String(bytes, Charsets.UTF_8))
                } ?: error("Cannot open backup")
                val count = researchStore.importJson(data)
                researchBackupMessage = "調査DBを復元しました（追加 $count 件、既存データは保持）"
            } catch (e: Exception) {
                researchBackupMessage = "調査DB復元失敗: " + (e.message ?: "不明なエラー")
            }
        }
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        try {
            backupMessage = when {
                uri == null -> "保存を取り消しました"
                !stillCurrent() || pendingRevision != settings.revision() -> "設定が変わったため保存を中止しました"
                else -> {
                    SettingsBackup.export(context, uri, backupPassword, settings, pendingScreen)
                    "暗号化バックアップを保存しました"
                }
            }
        } catch (_: Exception) {
            backupMessage = "保存できませんでした。保存先の内容を確認してください"
        } finally {
            finishBackup()
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !stillCurrent()) {
            backupMessage = "復元を中止しました"
            finishBackup()
        } else {
            scope.launch {
                try {
                    backupMessage = "復元内容を確認中…"
                    val patch = SettingsBackup.restore(context, uri, pendingPassword, settings, pendingRevision) {
                        stillCurrent()
                    }
                    saved.value = pendingScreen + patch
                    patch["apiKey"]?.let { apiKey = it }
                    patch["objective"]?.let { objective = it }
                    patch["model"]?.let { model = it }
                    patch["provider"]?.let { provider = it }
                    patch["reasoning"]?.let { reasoning = it }
                    patch["mode"]?.let { mode = it }
                    patch["lastPlanTitle"]?.let { planTitle = it }
                    patch["planFollowupDraft"]?.let { followupAnswer = it }
                    patch["lastPlan"]?.let {
                        result = it
                        guideSteps = if (it.isNotBlank()) stepsFromPlan(it) else emptyList()
                        planExpanded = it.isNotBlank()
                    }
                    backupMessage = "復元しました。モデル一覧は必要に応じて再取得してください"
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    backupMessage = "復元を中止しました"
                    throw cancelled
                } catch (_: Exception) {
                    backupMessage = if (settings.restoreUnknown) unknownMessage
                        else if (cancelledRestore) "復元を取り消しました"
                        else "復元を中止しました。設定変更・パスワード・ファイルを確認してください"
                } finally {
                    finishBackup()
                }
            }
        }
    }
    fun pickBackup(export: Boolean) {
        if (backupBusy || planning || visionReviewBusy || settings.restoreUnknown) return
        startBackup()
        try {
            if (export) exportBackup.launch("zero-agent-settings.json")
            else importBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
        } catch (_: Exception) {
            finishBackup()
            backupMessage = "ファイル選択を開始できませんでした"
        }
    }

    suspend fun loadModels() {
        if (settings.restoreUnknown) return
        val requestedKey = apiKey
        status = "MODELS LOADING"
        modelLoadMessage = "OpenRouterからモデル一覧を取得中…"
        try {
            val loaded = openRouter.fetchModels(requestedKey)
            if (settings.restoreUnknown || requestedKey != apiKey) {
                status = "READY"
                modelLoadMessage = "モデル一覧を再取得してください"
                return
            }
            models = loaded
            modelLoadMessage = "${loaded.size}件のモデルを取得しました"
            status = "READY"
        } catch (e: Exception) {
            modelLoadMessage = "モデル取得を中止しました"
            status = "FAILED"
        }
    }

    LaunchedEffect(Unit) { if (result.isNotBlank()) guideSteps = stepsFromPlan(result) }

    LaunchedEffect(Unit) { loadModels() }

    val filteredModels = models.filter { BackupV1.providerFor(it.id) == provider }

    MaterialTheme {
        if (!blocked && browserOpen && guideSteps.isNotEmpty()) {
            GuidedBrowser(guideSteps, apiKey, model, objective) { browserOpen = false }
        } else Scaffold { padding ->
            Column(Modifier.padding(padding).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (blocked) Text(unknownMessage)
                Text("ZERO AGENT", style = MaterialTheme.typography.headlineLarge)
                Text("調査キーワードDB バックアップ", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { exportArchive.launch("zero-agent-research-full.zip") },
                    modifier = Modifier.fillMaxWidth()) { Text("画像を含む調査ZIPをバックアップ") }
                Button(onClick = { importArchive.launch(arrayOf("application/zip", "application/octet-stream")) },
                    modifier = Modifier.fillMaxWidth()) { Text("調査ZIPを復元（再インストール後）") }
                Text("ZIPはスクリーンショットを含みます。Downloadsなどアプリ外に保存してください。投稿の関連性は未検証です。")
                if (archiveMessage.isNotBlank()) Text(archiveMessage)
                Button(onClick = { exportResearch.launch("zero-agent-research-backup.json") },
                    modifier = Modifier.fillMaxWidth()) { Text("調査DBをダウンロードにバックアップ") }
                Button(onClick = { importResearch.launch(arrayOf("application/json", "text/plain")) },
                    modifier = Modifier.fillMaxWidth()) { Text("ダウンロードから調査DBを復元") }
                Text("保存時にファイル選択画面で「ダウンロード」を選んでください。アプリ削除前にバックアップが必要です。")
                if (researchBackupMessage.isNotBlank()) Text(researchBackupMessage)
                Button(onClick = { exportEvidenceReview.launch("zero-agent-evidence-review.json") },
                    modifier = Modifier.fillMaxWidth()) { Text("未検証の調査証拠一覧を書き出す") }
                Text("証拠一覧はJSON形式です。画像本体や復元機能は含まれません。")
                if (evidenceMessage.isNotBlank()) Text(evidenceMessage)
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("X調査時に画像をAIで自動判定（外部送信・API料金の可能性あり）",
                        modifier = Modifier.weight(1f))
                    Switch(checked = autoVisionReview, onCheckedChange = {
                        autoVisionReview = it
                        settings.put("autoVisionReview", it.toString())
                    })
                }
                Text("有効時のみ、X調査で撮影した画像をOpenRouterへ自動送信します。画像に個人情報が映る可能性があります。モデルが画像入力に対応している必要があります。")
                OutlinedTextField(value = visionQuery, onValueChange = { visionQuery = it.take(80) },
                    label = { Text("画像判定する検索キーワード") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { chooseVisionScreenshot.launch(arrayOf("image/png")) },
                    enabled = !blocked && !backupBusy && !visionReviewBusy && apiKey.isNotBlank() && model.isNotBlank() && visionQuery.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("画像を選んでAI関連性判定（外部送信）") }
                Text("選択したPNG画像はOpenRouterの選択モデルへ送信されます。費用が発生する場合があります。画面の関連性判定のみで、投稿URLやいいね数は未検証です。")
                if (visionReviewStatus.isNotBlank()) Text(visionReviewStatus)

                Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Chrome AI操作を有効化（ユーザー補助設定）") }
                Text("Creator Agent: $status")
                Text("操作モード: $mode")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !blocked, onClick = { mode = "AGENT" }) { Text("AI") }
                    Button(enabled = !blocked, onClick = { mode = "HUMAN"; status = "HUMAN CONTROL" }) { Text("人間") }
                    Button(enabled = !blocked, onClick = { mode = "HYBRID"; status = "READY" }) { Text("HYBRID") }
                }
                HorizontalDivider()
                Text("Bitcoin TESTNET", style = MaterialTheme.typography.titleLarge)
                Text("残高: $balance sats")
                Text("受取: $address")
                if (!wallet.hasWallet()) Button(onClick = { wallet.createWallet(); address = wallet.getReceiveAddress() ?: "生成エラー"; balance = wallet.getBalanceSats() }) { Text("Testnetウォレットを作成") }
                Text("※ Testnet専用。実BTCは送らないでください。")
                HorizontalDivider()
                Text("OpenRouter AI", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(enabled = !blocked, value = apiKey, onValueChange = { apiKey = it }, label = { Text("API Key（企画生成時に必要）") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Button(enabled = !blocked && !backupBusy && status != "MODELS LOADING", onClick = { scope.launch { loadModels() } }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (status == "MODELS LOADING") "取得中…" else "最新モデル一覧を再取得")
                }
                Text(modelLoadMessage, style = MaterialTheme.typography.bodySmall)

                ExposedDropdownMenuBox(expanded = providerMenu, onExpandedChange = { providerMenu = !providerMenu }) {
                    OutlinedTextField(value = provider, onValueChange = {}, readOnly = true, label = { Text("AI系統") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(providerMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                        providers.forEach { p -> DropdownMenuItem(enabled = !blocked, text = { Text(p) }, onClick = { provider = p; model = ""; providerMenu = false }) }
                    }
                }

                ExposedDropdownMenuBox(expanded = modelMenu, onExpandedChange = { if (filteredModels.isNotEmpty()) modelMenu = !modelMenu }) {
                    OutlinedTextField(value = model.ifBlank { if (models.isEmpty()) "モデル一覧を取得中" else if (filteredModels.isEmpty()) "該当モデルなし" else "モデルを選択" }, onValueChange = {}, readOnly = true, label = { Text("モデル (${filteredModels.size})") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(modelMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                        filteredModels.forEach { m -> DropdownMenuItem(enabled = !blocked, text = { Text("${m.name}\n${m.id}") }, onClick = { model = m.id; modelMenu = false }) }
                    }
                }

                ExposedDropdownMenuBox(expanded = reasoningMenu, onExpandedChange = { reasoningMenu = !reasoningMenu }) {
                    OutlinedTextField(value = reasoning, onValueChange = {}, readOnly = true, label = { Text("思考レベル") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(reasoningMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = reasoningMenu, onDismissRequest = { reasoningMenu = false }) { reasoningOptions.forEach { r -> DropdownMenuItem(enabled = !blocked, text = { Text(r) }, onClick = { reasoning = r; reasoningMenu = false }) } }
                }
                Text("使用モデル: ${model.ifBlank { "未選択" }}")
                OutlinedTextField(enabled = !blocked, value = objective, onValueChange = { objective = it }, label = { Text("目的") }, modifier = Modifier.fillMaxWidth())
                Button(modifier = Modifier.fillMaxWidth().height(64.dp), enabled = !blocked && !backupBusy && !planning && status != "PLANNING" && apiKey.isNotBlank() && model.isNotBlank(), onClick = {
                    planning = true
                    val request = screenValues()
                    scope.launch {
                        status = "PLANNING"
                        try {
                            if (settings.restoreUnknown || request != screenValues()) return@launch
                            val plan = openRouter.createPlan(apiKey, model, objective, reasoning)
                            if (settings.restoreUnknown || request != screenValues()) return@launch
                            result = plan
                            planTitle = titleFromPlan(plan, objective)
                            followupAnswer = ""
                            guideSteps = stepsFromPlan(plan)
                            planExpanded = true
                            status = "PLAN READY"
                            guideMessage = "企画が完成したため、ブラウザを開いてページ移動・スクリーンショットを自動実行します"
                            browserOpen = true
                        } catch (_: Exception) {
                            guideMessage = "企画生成を中止しました"
                            status = "FAILED"
                        } finally {
                            if (status == "PLANNING") status = "READY"
                            planning = false
                        }
                    }
                }) { Text("企画生成・拡散案を作る") }
                if (result.isNotBlank()) {
                    ElevatedCard(onClick = { planExpanded = !planExpanded }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(planTitle.ifBlank { "生成した企画" }, style = MaterialTheme.typography.titleMedium)
                            Text(if (planExpanded) "タップして閉じる" else "タップして提案とブラウザ操作を開く", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (planExpanded) {
                        Text("AIの提案", style = MaterialTheme.typography.titleMedium)
                        Text(result)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !blocked && !backupBusy && !planning && !visionReviewBusy && backupPassword.length >= 12,
                                onClick = { pickBackup(true) },
                                modifier = Modifier.weight(1f)
                            ) { Text("企画を保存") }
                            OutlinedButton(
                                enabled = !blocked && !backupBusy && !planning && !visionReviewBusy && backupPassword.isNotEmpty(),
                                onClick = { pickBackup(false) },
                                modifier = Modifier.weight(1f)
                            ) { Text("企画を読み込み") }
                        }
                        Text("下の外部バックアップ欄でパスワードを設定してください。企画・モデル・APIキーを暗号化してzero-agent-settings.jsonに保存します。", style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                        Text("AIからの質問に回答", style = MaterialTheme.typography.titleMedium)
                        Text("上の企画で聞かれた内容を入力し、回答を反映した企画を再生成できます。")
                        OutlinedTextField(
                            enabled = !blocked,
                            value = followupAnswer,
                            onValueChange = { followupAnswer = it },
                            label = { Text("回答・追加指示") },
                            placeholder = { Text("例：CP名は〇〇、参考アカウントは△△、画風はアニメ調") },
                            minLines = 3,
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            enabled = !blocked && followupAnswer.isNotBlank() && !backupBusy && !planning && status != "PLANNING" && apiKey.isNotBlank() && model.isNotBlank(),
                            onClick = {
                                val answer = followupAnswer.trim()
                                planning = true
                                val request = screenValues()
                                val previousPlan = result.take(6000)
                                scope.launch {
                                    status = "PLANNING"
                                    try {
                                        if (settings.restoreUnknown || request != screenValues()) return@launch
                                        val refinedGoal = objective + "\n\n前回の企画・AIの質問:\n" + previousPlan +
                                            "\n\nユーザーからの回答・追加指示:\n" + answer +
                                            "\n\n上記の回答を踏まえて、具体的な次のアクションを含む更新版企画を作成してください。"
                                        val updated = openRouter.createPlan(apiKey, model, refinedGoal, reasoning)
                                        if (settings.restoreUnknown || request != screenValues()) return@launch
                                        result = updated
                                        planTitle = titleFromPlan(updated, objective)
                                        guideSteps = stepsFromPlan(updated)
                                        followupAnswer = ""
                                        planExpanded = true
                                        status = "PLAN READY"
                                        browserOpen = true
                                    } catch (e: Exception) {
                                        guideMessage = "回答の送信を中止しました"
                                        status = "FAILED"
                                    } finally {
                                        if (status == "PLANNING") status = "READY"
                                        planning = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("回答を送って企画を更新") }
                        Button(onClick = { browserOpen = true }, enabled = !blocked && !backupBusy && guideSteps.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text("この企画をアプリ内ブラウザで進める")
                        }
                    }
                }
                if (guideMessage.isNotBlank()) Text(guideMessage)

                HorizontalDivider()
                Text("外部バックアップ（暗号化）", style = MaterialTheme.typography.titleLarge)
                Text("APIキー・行動目標・モデル・AI系統・思考レベル・操作モード・現在の企画・回答下書きを、選んだ保存先に暗号化して書き出します。")
                OutlinedTextField(
                    value = backupPassword,
                    onValueChange = { backupPassword = it },
                    label = { Text("バックアップ用パスワード（12文字以上）") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = !blocked && !backupBusy && !planning && !visionReviewBusy && backupPassword.length >= 12,
                    onClick = { pickBackup(true) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("外部ファイルに暗号化保存") }
                OutlinedButton(
                    enabled = !blocked && !backupBusy && !planning && !visionReviewBusy && backupPassword.isNotEmpty(),
                    onClick = { pickBackup(false) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("外部ファイルから復元") }
                if (backupMessage.isNotBlank()) Text(backupMessage)
                if (backupBusy && backupMessage.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        cancelledRestore = true
                        backupMessage = "復元を取り消しました"
                    }, enabled = !cancelledRestore) { Text("復元を取り消す") }
                }
                Text("バックアップ用パスワードを忘れると復元できません。ファイルとパスワードは別々に管理してください。")
                Text("通常の設定は端末内に暗号化保存し、次回起動時に復元します。モデル一覧は起動時に更新します。")
            }
        }
    }
}
