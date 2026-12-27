package com.zeroagent.app

import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.zeroagent.app.openrouter.CatalogLoader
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
        setContent { ZeroAgentApp(WalletManager(this), LocalSettings(this), lifecycle) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZeroAgentApp(wallet: WalletManager, settings: LocalSettings, lifecycle: Lifecycle) {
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
    var modelLoadMessage by remember { mutableStateOf("公開一覧は手動取得です。APIキーは送信しません") }
    var loadingModels by remember { mutableStateOf(false) }
    val catalog = remember(scope, openRouter) {
        CatalogLoader(scope, openRouter::fetchModels, { loaded, message, busy ->
            if (loaded != null) models = loaded
            modelLoadMessage = message
            loadingModels = busy
        })
    }
    DisposableEffect(lifecycle, catalog) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) catalog.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            catalog.cancel()
        }
    }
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
    var backupMessage by remember { mutableStateOf("") }
    var planning by remember { mutableStateOf(false) }
    val plans = remember(scope) { PlanRequests(scope) }

    fun planStopped() {
        planning = false
        status = "STOPPED"
        guideMessage = "企画の処理を停止しました。課金状況は未確認です。自動再送はしません。"
    }

    fun cancelPlan() {
        if (plans.cancel()) planStopped()
    }

    fun changeSettings() {
        cancelPlan()
        usageJournal.settingsChanged()
    }

    DisposableEffect(lifecycle, plans) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP ||
                event == Lifecycle.Event.ON_DESTROY) cancelPlan()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            plans.cancel()
        }
    }

    fun submitPlan(update: Boolean) {
        fun snapshot() = PlanInput(apiKey, model, objective, reasoning, provider, mode,
            result, planTitle, followupAnswer, update)
        val request = snapshot()
        plans.start(
            input = request,
            current = {
                lifecycle.currentState == Lifecycle.State.RESUMED && !browserOpen && request.matches(snapshot())
            },
            create = openRouter::createPlan,
            waiting = {
                planning = true
                status = "PLANNING"
                guideMessage = "企画の応答を待っています"
            },
            stopped = ::planStopped,
            accept = { text ->
                val title = titleFromPlan(text, request.goal)
                val steps = stepsFromPlan(text)
                settings.putBatch("lastPlan" to text, "lastPlanTitle" to title, "planFollowupDraft" to "")
                result = text
                planTitle = title
                guideSteps = steps
                followupAnswer = ""
                planExpanded = true
                planning = false
                status = "PLAN READY"
                guideMessage = "企画が完成しました"
                browserOpen = true
            }
        )
    }

    fun saveCurrentPlanToSettings() {
        cancelPlan()
        settings.putBatch(
            "objective" to objective, "lastPlan" to result, "lastPlanTitle" to planTitle,
            "planFollowupDraft" to followupAnswer, "apiKey" to apiKey, "model" to model,
            "provider" to provider, "reasoning" to reasoning, "mode" to mode
        )
    }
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
        if (uri != null) {
            try {
                SettingsBackup.export(context, uri, backupPassword, settings)
                backupMessage = "暗号化バックアップを保存しました"
            } catch (e: Exception) {
                backupMessage = "バックアップを保存できませんでした"
            }
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                changeSettings()
                catalog.cancel()
                SettingsBackup.restore(context, uri, backupPassword, settings)
                apiKey = settings.get("apiKey")
                objective = settings.get("objective")
                model = settings.get("model")
                provider = settings.get("provider", "OpenAI")
                reasoning = settings.get("reasoning", "high")
                mode = settings.get("mode", "HYBRID")
                result = settings.get("lastPlan", "")
                planTitle = settings.get("lastPlanTitle", "")
                followupAnswer = settings.get("planFollowupDraft", "")
                guideSteps = if (result.isNotBlank()) stepsFromPlan(result) else emptyList()
                planExpanded = result.isNotBlank()
                guideMessage = ""
                status = "READY"
                backupMessage = "復元しました。モデル一覧は必要に応じて再取得してください"
            } catch (e: Exception) {
                backupMessage = "復元失敗（パスワード・ファイルを確認）: ${e.message ?: "不明なエラー"}"
            }
        }
    }


    fun beginExport() {
        try {
            saveCurrentPlanToSettings()
            backupMessage = ""
            exportBackup.launch("zero-agent-settings.json")
        } catch (_: Exception) {
            backupMessage = "保存を開始できませんでした"
        }
    }

    fun beginRestore() {
        cancelPlan()
        backupMessage = ""
        try {
            importBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
        } catch (_: Exception) {
            backupMessage = "復元を開始できませんでした"
        }
    }

    // Persist selections immediately; restore them on the next app launch.
    LaunchedEffect(mode) { settings.put("mode", mode) }
    LaunchedEffect(apiKey) { settings.put("apiKey", apiKey) }
    LaunchedEffect(provider) { settings.put("provider", provider) }
    LaunchedEffect(model) { settings.put("model", model) }
    LaunchedEffect(reasoning) { settings.put("reasoning", reasoning) }
    LaunchedEffect(objective) { settings.put("objective", objective) }
    LaunchedEffect(Unit) { if (result.isNotBlank()) guideSteps = stepsFromPlan(result) }


    fun matchesProvider(id: String): Boolean = when (provider) {
        "OpenAI" -> id.startsWith("openai/")
        "Gemini" -> id.startsWith("google/") && id.contains("gemini", true)
        "Claude" -> id.startsWith("anthropic/") && id.contains("claude", true)
        "Grok" -> (id.startsWith("x-ai/") || id.startsWith("xai/")) && id.contains("grok", true)
        else -> !id.startsWith("openai/") && !(id.startsWith("google/") && id.contains("gemini", true)) && !(id.startsWith("anthropic/") && id.contains("claude", true)) && !((id.startsWith("x-ai/") || id.startsWith("xai/")) && id.contains("grok", true))
    }
    val filteredModels = models.filter { matchesProvider(it.id) }

    MaterialTheme {
        if (browserOpen && guideSteps.isNotEmpty()) {
            GuidedBrowser(guideSteps, apiKey, model, objective, lifecycle) { browserOpen = false }
        } else Scaffold { padding ->
            Column(Modifier.padding(padding).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("ZERO AGENT", style = MaterialTheme.typography.headlineLarge)
                Text("調査キーワードDB バックアップ", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { cancelPlan(); exportArchive.launch("zero-agent-research-full.zip") },
                    modifier = Modifier.fillMaxWidth()) { Text("画像を含む調査ZIPをバックアップ") }
                Button(onClick = { cancelPlan(); importArchive.launch(arrayOf("application/zip", "application/octet-stream")) },
                    modifier = Modifier.fillMaxWidth()) { Text("調査ZIPを復元（再インストール後）") }
                Text("ZIPはスクリーンショットを含みます。Downloadsなどアプリ外に保存してください。投稿の関連性は未検証です。")
                if (archiveMessage.isNotBlank()) Text(archiveMessage)
                Button(onClick = { cancelPlan(); exportResearch.launch("zero-agent-research-backup.json") },
                    modifier = Modifier.fillMaxWidth()) { Text("調査DBをダウンロードにバックアップ") }
                Button(onClick = { cancelPlan(); importResearch.launch(arrayOf("application/json", "text/plain")) },
                    modifier = Modifier.fillMaxWidth()) { Text("ダウンロードから調査DBを復元") }
                Text("保存時にファイル選択画面で「ダウンロード」を選んでください。アプリ削除前にバックアップが必要です。")
                if (researchBackupMessage.isNotBlank()) Text(researchBackupMessage)
                Button(onClick = { cancelPlan(); exportEvidenceReview.launch("zero-agent-evidence-review.json") },
                    modifier = Modifier.fillMaxWidth()) { Text("未検証の調査証拠一覧を書き出す") }
                Text("証拠一覧はJSON形式です。画像本体や復元機能は含まれません。")
                if (evidenceMessage.isNotBlank()) Text(evidenceMessage)
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("X調査時に画像をAIで自動判定（外部送信・API料金の可能性あり）",
                        modifier = Modifier.weight(1f))
                    Switch(checked = autoVisionReview, onCheckedChange = {
                        cancelPlan()
                        autoVisionReview = it
                        settings.put("autoVisionReview", it.toString())
                    })
                }
                Text("有効時のみ、X調査で撮影した画像をOpenRouterへ自動送信します。画像に個人情報が映る可能性があります。モデルが画像入力に対応している必要があります。")
                OutlinedTextField(value = visionQuery, onValueChange = { visionQuery = it.take(80) },
                    label = { Text("画像判定する検索キーワード") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { cancelPlan(); chooseVisionScreenshot.launch(arrayOf("image/png")) },
                    enabled = !visionReviewBusy && apiKey.isNotBlank() && model.isNotBlank() && visionQuery.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()) { Text("画像を選んでAI関連性判定（外部送信）") }
                Text("選択したPNG画像はOpenRouterの選択モデルへ送信されます。費用が発生する場合があります。画面の関連性判定のみで、投稿URLやいいね数は未検証です。")
                if (visionReviewStatus.isNotBlank()) Text(visionReviewStatus)

                Button(onClick = { cancelPlan(); context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Chrome AI操作を有効化（ユーザー補助設定）") }
                Text("Creator Agent: $status")
                Text("操作モード: $mode")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { changeSettings(); mode = "AGENT" }) { Text("AI") }
                    Button(onClick = { changeSettings(); mode = "HUMAN"; status = "HUMAN CONTROL" }) { Text("人間") }
                    Button(onClick = { changeSettings(); mode = "HYBRID"; status = "READY" }) { Text("HYBRID") }
                }
                HorizontalDivider()
                Text("Bitcoin TESTNET", style = MaterialTheme.typography.titleLarge)
                Text("残高: $balance sats")
                Text("受取: $address")
                if (!wallet.hasWallet()) Button(onClick = { wallet.createWallet(); address = wallet.getReceiveAddress() ?: "生成エラー"; balance = wallet.getBalanceSats() }) { Text("Testnetウォレットを作成") }
                Text("※ Testnet専用。実BTCは送らないでください。")
                HorizontalDivider()
                Text("OpenRouter AI", style = MaterialTheme.typography.titleLarge)
                UsagePanel()
                OutlinedTextField(value = apiKey, onValueChange = { changeSettings(); catalog.cancel(); apiKey = it }, label = { Text("API Key（企画生成時に必要）") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Button(enabled = !loadingModels, onClick = {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) catalog.click()
                }, modifier = Modifier.fillMaxWidth()) {
                    Text("公開モデル一覧を取得（キー送信なし）")
                }
                if (loadingModels) TextButton(onClick = catalog::cancel) { Text("一覧取得を中止") }
                Text(modelLoadMessage, style = MaterialTheme.typography.bodySmall)

                ExposedDropdownMenuBox(expanded = providerMenu, onExpandedChange = { providerMenu = !providerMenu }) {
                    OutlinedTextField(value = provider, onValueChange = {}, readOnly = true, label = { Text("AI系統") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(providerMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                        providers.forEach { p -> DropdownMenuItem(text = { Text(p) }, onClick = { changeSettings(); catalog.cancel(); if (provider != p) model = ""; provider = p; providerMenu = false }) }
                    }
                }

                ExposedDropdownMenuBox(expanded = modelMenu, onExpandedChange = { if (filteredModels.isNotEmpty()) modelMenu = !modelMenu }) {
                    OutlinedTextField(value = model.ifBlank { if (models.isEmpty()) "一覧未取得" else if (filteredModels.isEmpty()) "該当モデルなし" else "モデルを選択" }, onValueChange = {}, readOnly = true, label = { Text("モデル (${filteredModels.size})") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(modelMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                        filteredModels.forEach { m -> DropdownMenuItem(text = { Text("${m.name}\n${m.id}") }, onClick = { changeSettings(); catalog.cancel(); model = m.id; modelMenu = false }) }
                    }
                }

                ExposedDropdownMenuBox(expanded = reasoningMenu, onExpandedChange = { reasoningMenu = !reasoningMenu }) {
                    OutlinedTextField(value = reasoning, onValueChange = {}, readOnly = true, label = { Text("思考レベル") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(reasoningMenu) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = reasoningMenu, onDismissRequest = { reasoningMenu = false }) { reasoningOptions.forEach { r -> DropdownMenuItem(text = { Text(r) }, onClick = { changeSettings(); reasoning = r; reasoningMenu = false }) } }
                }
                var manualId by remember { mutableStateOf("") }
                OutlinedTextField(value = manualId, onValueChange = { manualId = it },
                    singleLine = true, label = { Text("モデルIDを手入力（任意）") }, modifier = Modifier.fillMaxWidth())
                TextButton(enabled = manualId.length <= 256 && OpenRouterActionGateway.validModel(manualId.trim()), onClick = {
                    catalog.cancel()
                    changeSettings()
                    model = manualId.trim()
                    manualId = ""
                }) { Text("入力したモデルIDを使用") }
                Text("使用モデル: ${model.ifBlank { "未選択" }}")
                OutlinedTextField(value = objective, onValueChange = { changeSettings(); objective = it }, label = { Text("目的") }, modifier = Modifier.fillMaxWidth())
                Button(modifier = Modifier.fillMaxWidth().height(64.dp), enabled = !planning && apiKey.isNotBlank() && model.isNotBlank(), onClick = {
                    submitPlan(update = false)
                }) { Text("企画生成・拡散案を作る") }
                if (planning) {
                    Text("企画の応答を待っています")
                    TextButton(onClick = ::cancelPlan) { Text("企画の処理を中止") }
                }
                if (followupAnswer.isNotBlank()) Text("新しい企画が完成すると、現在の回答下書きは消去されます。")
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
                                enabled = backupPassword.length >= 12,
                                onClick = ::beginExport,
                                modifier = Modifier.weight(1f)
                            ) { Text("企画を保存") }
                            OutlinedButton(
                                enabled = backupPassword.isNotEmpty(),
                                onClick = ::beginRestore,
                                modifier = Modifier.weight(1f)
                            ) { Text("企画を読み込み") }
                        }
                        Text("下の外部バックアップ欄でパスワードを設定してください。企画・モデル・APIキーを暗号化してzero-agent-settings.jsonに保存します。", style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                        Text("AIからの質問に回答", style = MaterialTheme.typography.titleMedium)
                        Text("上の企画で聞かれた内容を入力し、回答を反映した企画を再生成できます。")
                        OutlinedTextField(
                            value = followupAnswer,
                            onValueChange = {
                                cancelPlan()
                                followupAnswer = it
                                try {
                                    settings.put("planFollowupDraft", it)
                                } catch (_: Exception) {
                                    guideMessage = "回答の下書きを端末に保存できませんでした"
                                }
                            },
                            label = { Text("回答・追加指示") },
                            placeholder = { Text("例：CP名は〇〇、参考アカウントは△△、画風はアニメ調") },
                            minLines = 3,
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            enabled = followupAnswer.isNotBlank() && !planning && apiKey.isNotBlank() && model.isNotBlank(),
                            onClick = {
                                submitPlan(update = true)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("回答を送って企画を更新") }
                        Button(onClick = { cancelPlan(); browserOpen = true }, enabled = guideSteps.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text("この企画をアプリ内ブラウザで進める")
                        }
                    }
                }
                if (!planning && guideMessage.isNotBlank()) Text(guideMessage)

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
                    enabled = backupPassword.length >= 12,
                    onClick = ::beginExport,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("外部ファイルに暗号化保存") }
                OutlinedButton(
                    enabled = backupPassword.isNotEmpty(),
                    onClick = ::beginRestore,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("外部ファイルから復元") }
                if (backupMessage.isNotBlank()) Text(backupMessage)
                Text("バックアップ用パスワードを忘れると復元できません。ファイルとパスワードは別々に管理してください。")
                Text("通常の設定は端末内に暗号化保存し、次回起動時に復元します。モデル一覧は「公開モデル一覧を取得」で手動更新します。")
            }
        }
    }
}
