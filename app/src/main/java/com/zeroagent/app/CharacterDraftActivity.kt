package com.zeroagent.app

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.EditText
import android.text.InputType
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Human-reviewed SeaArt handoff; imported images stay in private app storage. */
class CharacterDraftActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var detachScan: (() -> Unit)? = null
    private lateinit var body: LinearLayout
    private lateinit var store: CharacterDraftStore
    private var pendingId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = CharacterDraftStore(this)
        val scroll = ScrollView(this).apply { fitsSystemWindows = true }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(18, 24, 18, 32)
        }
        scroll.addView(body)
        setContentView(scroll)
        render()
    }
    private lateinit var folderStatus: TextView

    override fun onResume() {
        super.onResume()
        // Returning from the picker (including cancellation) must never start an import.
        val settings = LocalSettings(this)
        val access = SeaArtFolder.access(this, settings.get(SeaArtFolder.KEY))
        folderStatus.text = folderMessage(settings, access)
        if (access != FolderAccess.READY && settings.get("seaartPendingState") in
                setOf(SeaArtCopyGuard.REQUEST, SeaArtCopyGuard.PREPARED, SeaArtImportPolicy.READY)) {
            SeaArtDownloadImporter.configure {
                SeaArtDownloadImporter.pause(settings, access)
                true
            }
            render()
        }
    }

    private var selection: List<String>? = null

    private fun folderContext(settings: LocalSettings) = listOf(
        settings.get("seaartPendingState"), settings.get("seaartPendingId"),
        settings.get("seaartPendingSince"), settings.get(SeaArtFolder.KEY),
        settings.get("seaartCopyProof"), settings.get("seaartImportReservation"),
        settings.get("seaartDownloadRequest"), SeaArtFolder.request { settings.get(it) }
    )

    private fun chooseFolder() {
        val settings = LocalSettings(this)
        val ready = SeaArtDownloadImporter.configure {
            val state = settings.get("seaartPendingState")
            val reservation = settings.get("seaartImportReservation")
            val waiting = SeaArtImportPolicy.waiting(state, reservation)
            if (waiting != null) {
                if (!SeaArtFolder.matches(SeaArtFolder.request { settings.get(it) },
                        settings.get(SeaArtImportPolicy.RECORD), reservation) ||
                    !settings.putAllDurably("seaartPendingState" to waiting)) return@configure false
            } else if (state.startsWith("awaiting_") || state.endsWith("_unknown") ||
                state == SeaArtCopyGuard.VERIFYING || state == SeaArtImportPolicy.BLOCKED ||
                reservation.isNotEmpty()) return@configure false
            selection = folderContext(settings)
            true
        }
        if (!ready) {
            notify("処理中です。停止または取込終了後に再選択してください")
            return
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(SeaArtFolder.RW or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, 102)
        } catch (_: android.content.ActivityNotFoundException) {
            selection = null
            notify("フォルダ選択を開けません。保存先は変更していません")
        }
    }

    override fun onDestroy() {
        detachScan?.invoke()
        scope.cancel()
        super.onDestroy()
    }
    private fun label(value: String, size: Float = 15f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(Color.BLACK); setPadding(8, 12, 8, 12)
    }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value; setOnClickListener { action() }
    }
    private fun notify(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    private fun copyUncertain(settings: LocalSettings) =
        settings.get("seaartPendingState") in setOf(SeaArtCopyGuard.STARTED, SeaArtCopyGuard.INTERRUPTED) ||
            settings.get("seaartImportReservation").isNotEmpty()

    private fun folderMessage(settings: LocalSettings, access: FolderAccess) =
        if (access != FolderAccess.READY && copyUncertain(settings))
            "保存先の読み書き権限を確認できません。コピー結果は不明のままです"
        else access.message

    private fun render(manualStatus: String? = null) {
        body.removeAllViews()
        body.addView(label("SeaArt画像生成・投稿準備", 22f))
        body.addView(label("Xで抽出した未検証のいいね数からAIがオリジナルのアニメキャラ案を選びます。いいね数の予測は保証されません。"))
        body.addView(label("直近の操作診断: " + LocalSettings(this).get("seaartLastError", "なし")))
        body.addView(button("SeaArt操作ログを表示・更新") {
            val log = LocalSettings(this).get("seaartActionLog")
            android.app.AlertDialog.Builder(this)
                .setTitle("SeaArt自動操作ログ")
                .setMessage(log.ifBlank { "まだ操作ログがありません。自動操作を開始してください。" })
                .setPositiveButton("閉じる", null)
                .setNeutralButton("コピー") { _, _ ->
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("SeaArt操作ログ", log))
                    notify("操作ログをコピーしました")
                }
                .show()
        })
        body.addView(button("SeaArt操作ログをクリア") {
            LocalSettings(this).put("seaartActionLog", "")
            notify("操作ログをクリアしました")
        })
        val handoff = LocalSettings(this)
        val stage = handoff.get("seaartPendingState")
        val proof = handoff.get("seaartCopyProof")
        val uncertain = copyUncertain(handoff)
        val status = when {
            uncertain -> SeaArtCopyGuard.STARTED
            stage == LOCAL_PENDING || stage == SeaArtImportPolicy.RESELECT_PROOF -> "permission_needed"
            stage == SeaArtCopyGuard.VERIFYING -> stage
            else -> manualStatus
        }
        if (manualStatus != null && status != null) notify(manualImportMessage(status))
        body.addView(label("").apply { showSeaArtStatus(stage, status) })
        when {
            uncertain -> Unit
            stage == SeaArtCopyGuard.PREPARED && proof.isNotBlank() -> {
                body.addView(label(SeaArtCopyGuard.BEFORE))
                body.addView(button("確認済みの端末画像だけを再照合してコピー復旧") {
                    scope.launch {
                        val result = SeaArtDownloadImporter.scan(this@CharacterDraftActivity, proof)
                        notify(result.detail.ifBlank { "復旧対象が変わったため保留しました" })
                        render()
                    }
                })
            }
            stage == "copy_stopped" -> body.addView(label("コピー開始前に中止しました"))
            stage == SeaArtCopyGuard.LOCAL -> body.addView(label("端末への取り込み後、自動操作は停止中です"))
            stage == SeaArtCopyGuard.PREPARED -> body.addView(label(SeaArtCopyGuard.CONFLICT))
        }
        if (stage == "x_post_review_pending") {
            body.addView(label("画像生成・保存が完了しました。X投稿用の画像と文章を確認してください。", 18f))
            body.addView(button("X投稿画面を開く（投稿前に確認）") {
                val uris = handoff.get("seaartPostCopyUris").split("|")
                    .filter { it.isNotBlank() }.take(4).map(Uri::parse)
                if (uris.isEmpty()) {
                    notify("投稿用画像がありません。保存ログを確認してください")
                    return@button
                }
                val draftId = handoff.get("seaartPendingId")
                val drafts = store.list()
                val draft = (0 until drafts.length()).mapNotNull { drafts.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == draftId }
                val caption = draft?.optString("caption").orEmpty().take(280)
                val share = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "image/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra(Intent.EXTRA_TEXT, caption)
                    if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.single())
                    else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    clipData = ClipData.newUri(contentResolver, "SeaArt post image", uris.first()).apply {
                        uris.drop(1).forEach { addItem(ClipData.Item(it)) }
                    }
                    setPackage("com.twitter.android")
                }
                try {
                    startActivity(share)
                } catch (_: android.content.ActivityNotFoundException) {
                    share.setPackage(null)
                    startActivity(Intent.createChooser(share, "Xへ画像を共有"))
                }
            })
            body.addView(label("Xで投稿ボタンを押すまでは公開されません。画像が5枚以上ある場合は最初の4枚を共有します。"))
        }
        folderStatus = label(folderMessage(handoff, SeaArtFolder.access(this, handoff.get(SeaArtFolder.KEY))))
        body.addView(folderStatus)
        when (stage) {
            LOCAL_PENDING, SeaArtImportPolicy.RESELECT_PROOF ->
                body.addView(label("元の保存先を再選択してください。選択だけではコピーしません"))
            SeaArtImportPolicy.READY -> body.addView(label("下の照合ボタンで1枚だけ取り込みます"))
        }
        body.addView(button("SeaArt保存先フォルダを選択・再設定") { chooseFolder() })
        val request = handoff.get(SeaArtImportPolicy.RECORD)
        detachScan?.invoke()
        val scanButton = Button(this)
        body.addView(scanButton)
        detachScan = scanButton.bindManualScan(scope, manualScan, ::render) { started ->
            SeaArtDownloadImporter.scan(this, manualRequest = request, onScanStart = started).status
        }
        body.addView(button("AIにキャラを選ばせて生成案を作成（OpenRouter料金あり）") {
            val settings = LocalSettings(this)
            if (settings.get("apiKey").isBlank() || settings.get("model").isBlank()) {
                notify("OpenRouter APIキーとモデルを設定してください")
                return@button
            }
            scope.launch {
                try {
                    val observations = ResearchEvidenceStore(this@CharacterDraftActivity).use { it.imageLikes() }
                    val draft = CharacterDraftPlanner.select(settings, observations)
                    store.add(draft)
                    render()
                } catch (e: Exception) { notify("キャラ選択失敗: " + e.message.orEmpty().take(130)) }
            }
        })
        val rows = store.list()
        body.addView(label("保存済み生成案: " + rows.length() + " 件", 18f))
        for (i in rows.length() - 1 downTo 0) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id")
            body.addView(label(row.optString("title") + " / " + row.optString("status"), 18f))
            body.addView(label(row.optString("rationale")))
            body.addView(label("生成プロンプト:\n" + row.optString("prompt")))
            body.addView(label("除外プロンプト:\n" + row.optString("negative_prompt")))
            body.addView(label("投稿用下書き:\n" + row.optString("caption")))
            val modelInput = EditText(this).apply {
                hint = "SeaArtモデル"
                setSingleLine(true)
                setText(row.optString("seaart_model", "GR-Illustrious 3in1"))
            }
            val loraInput = EditText(this).apply {
                hint = "LoRA名（任意）"
                setSingleLine(true)
                setText(row.optString("seaart_lora"))
            }
            body.addView(label("AIのLoRA候補: " + row.optString("lora_hint", "未提案")))
            body.addView(modelInput)
            body.addView(loraInput)
            body.addView(button("モデル・LoRAを保存") {
                store.updateGenerationSettings(id, modelInput.text.toString(), loraInput.text.toString())
                notify("モデル・LoRA設定を保存しました")
            })
            val repeatInput = EditText(this).apply { hint = "生成回数（1〜20）"; inputType = InputType.TYPE_CLASS_NUMBER; setText("1") }
            body.addView(repeatInput)
            body.addView(button("SeaArt指定回数生成を開始") {
                val count = repeatInput.text.toString().toIntOrNull()
                if (count == null || count !in 1..20) { notify("1〜20回を指定してください"); return@button }
                val settings = LocalSettings(this)
                if (!SeaArtDownloadImporter.configure {
                    val current = settings.get("seaartPendingState")
                    if (current in setOf(SeaArtCopyGuard.REQUEST, LOCAL_PENDING, SeaArtImportPolicy.READY,
                            SeaArtImportPolicy.BLOCKED, SeaArtCopyGuard.VERIFYING, SeaArtCopyGuard.PREPARED,
                            SeaArtImportPolicy.RESELECT_PROOF) || current.endsWith("_unknown") ||
                        settings.get("seaartImportReservation").isNotEmpty()) return@configure false
                    val access = SeaArtFolder.access(this, settings.get(SeaArtFolder.KEY))
                    if (access != FolderAccess.READY) {
                        notify(access.message)
                        return@configure false
                    }
                    settings.put("seaartCopyProof", "")
                    settings.put("seaartPendingId", id)
                    settings.put("seaartPendingPrompt", row.optString("prompt"))
                    settings.put("seaartPendingModel", modelInput.text.toString().ifBlank { "GR-Illustrious 3in1" })
                    settings.put("seaartPendingLora", loraInput.text.toString())
                    settings.put("seaartRepeatTotal", count.toString())
                    settings.put("seaartRepeatCompleted", "0")
                    settings.put("seaartImagesInRound", "0")
                    settings.put("seaartImportedNames", "")
                    settings.put("seaartPostCopyUris", "")
                    settings.put("seaartXHandoffReady", "")
                    settings.put("seaartLastError", "")
                    settings.put("seaartActionLog", "SeaArt自動操作開始: 下部の創作タブを優先\nChrome起動を要求しました。画面イベント待機中\n")
                    settings.put("seaartPendingState", "awaiting_create")
                    settings.put("seaartPendingSince", System.currentTimeMillis().toString())
                    true
                }) {
                    notify("保存先または保留中の処理を確認してください。生成は開始しません")
                    return@button
                }
                notify("SeaArtで創作→モデル→LoRA→生成を自動操作します。ログイン済みであることを確認してください")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.seaart.ai/ja/")))
                } catch (e: Exception) {
                    settings.put("seaartPendingState", "")
                    settings.put("seaartActionLog", settings.get("seaartActionLog") + "Chrome起動失敗: " + e.javaClass.simpleName + "\\n")
                    notify("SeaArtを開けません: " + e.message)
                }
            })
            body.addView(button("SeaArt自動操作を中止") {
                SeaArtDownloadImporter.stop(LocalSettings(this))
                notify("SeaArt操作を中止しました")
            })
            body.addView(button("プロンプトをコピーしてSeaArtを開く") {
                val prompt = row.optString("prompt") + "\nNegative: " + row.optString("negative_prompt")
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("SeaArt prompt", prompt))
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.seaart.ai/ja/")))
                } catch (e: Exception) { notify("SeaArtを開けません: " + e.message) }
            })
            body.addView(button("ダウンロード済みSeaArt画像を取り込む（投稿待ち）") {
                pendingId = id
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "image/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }, 101)
            })
            if (row.optString("status") == "ready_for_post_review") {
                body.addView(label("画像保存済み・次工程の投稿レビュー待ち。自動投稿は行いません。"))
            }
        }
    }
    @Deprecated("Legacy document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 102) {
            val original = selection
            selection = null
            val tree = data?.data
            if (resultCode != RESULT_OK || data == null || tree == null || original == null) {
                notify("フォルダの再設定を中止しました。保存先は変更していません")
                render()
                return
            }
            val settings = LocalSettings(this)
            val saved = SeaArtDownloadImporter.configure {
                if (original != folderContext(settings) || !DocumentsContract.isTreeUri(tree)) return@configure false
                val previous = settings.get(SeaArtFolder.KEY)
                val stage = settings.get("seaartPendingState")
                val pending = stage == LOCAL_PENDING || stage == SeaArtImportPolicy.RESELECT_PROOF
                val required = previous.takeIf { pending }
                val next = if (pending) SeaArtImportPolicy.selected(stage, settings.get("seaartCopyProof"),
                    settings.get("seaartImportReservation")) ?: return@configure false else stage
                SeaArtFolder.select(tree.toString(), data.flags, required,
                    take = { contentResolver.takePersistableUriPermission(tree, SeaArtFolder.RW) },
                    verify = { SeaArtFolder.access(this, tree.toString()) },
                    save = {
                        if (settings.putAllDurably(SeaArtFolder.KEY to tree.toString(),
                                "seaartPendingState" to next)) true
                        else {
                            settings.putAllDurably(SeaArtFolder.KEY to previous, "seaartPendingState" to stage)
                            false
                        }
                    })
            }
            notify(if (saved) "保存先の読み書き権限を確認しました"
                else "設定できません。保留中は元のフォルダを選び、読み書きを許可してください")
            render()
            return
        }
        if (requestCode != 101 || resultCode != RESULT_OK) return
        val id = pendingId ?: return
        pendingId = null
        val uri = data?.data ?: return
        try {
            if (store.attachImage(id, uri)) {
                notify("画像を端末内に保存しました。投稿準備完了")
                render()
            }
        } catch (e: Exception) { notify("画像保存失敗: " + e.message.orEmpty().take(100)) }
    }
}

internal fun TextView.showSeaArtStatus(state: String, manualStatus: String?) {
    text = if (manualStatus != null) "SeaArt操作状態: " + manualImportHandoff(manualStatus)
    else "SeaArt操作状態: $state。結果IDとダウンロード後のファイル名・日時が一致する場合だけ取り込みます。照合できない場合は手動で保存・選択してください。"
}

private val manualScan = ManualScanProgress()

internal fun Button.bindManualScan(
    scope: CoroutineScope,
    progress: ManualScanProgress,
    finished: (String?) -> Unit,
    scan: suspend (() -> Unit) -> String
): () -> Unit {
    var busy = false
    val unsubscribe = progress.observe { phase, status ->
        val wasBusy = busy
        busy = phase != ManualScanProgress.Phase.IDLE
        isEnabled = !busy
        text = when (phase) {
            ManualScanProgress.Phase.IDLE -> "SeaArtダウンロードを照合して自動取り込み"
            ManualScanProgress.Phase.WAITING -> "照合の開始待ち"
            ManualScanProgress.Phase.SCANNING -> "画像を照合中"
        }
        if (wasBusy && !busy) finished(status)
    }
    setOnClickListener {
        if (isEnabled) scope.launch(Dispatchers.Main.immediate) { progress.run(scan) }
    }
    return {
        setOnClickListener(null)
        unsubscribe()
    }
}
