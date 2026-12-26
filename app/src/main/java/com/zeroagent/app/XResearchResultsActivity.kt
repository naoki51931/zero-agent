package com.zeroagent.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.Build
import android.view.WindowInsets
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Read-only screen for locally saved, unverified X research observations. */
class XResearchResultsActivity : Activity() {
    private lateinit var body: LinearLayout
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun text(value: String, size: Float = 15f): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.BLACK)
        setPadding(18, 12, 18, 12)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "X調査結果"
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            if (Build.VERSION.SDK_INT >= 30) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            } else {
                fitsSystemWindows = true
            }
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(12, 16, 12, 20)
        }
        scroll.addView(body)
        setContentView(scroll)
        showResults()
    }

    private fun showResults() {
        body.removeAllViews()
        body.addView(text("X調査結果（端末内保存）", 22f))
        body.addView(Button(this).apply {
            text = "次の工程：AIキャラ選択 → SeaArt画像生成 → 投稿準備"
            setOnClickListener {
                startActivity(Intent(this@XResearchResultsActivity, CharacterDraftActivity::class.java))
            }
        })
        body.addView(text("画面から抽出した未検証の候補です。個別投稿の真偽・いいね数は確定していません。", 13f))
        try {
            val rows = ResearchEvidenceStore(this).use { store ->
                store.exportJson().optJSONArray("records")
            }
            val settings = LocalSettings(this)
            val configured = settings.get("apiKey").isNotBlank() && settings.get("model").isNotBlank()
            val enabled = settings.get("autoVisionReview") == "true"
            if (!configured || !enabled) {
                body.addView(text("画像解析を実行するには、OpenRouter APIキー・画像対応モデル・画像AI解析の許可を設定してください。" +
                    " 現在: APIキー=" + (if (settings.get("apiKey").isNotBlank()) "設定済" else "未設定") +
                    "、モデル=" + (if (settings.get("model").isNotBlank()) settings.get("model") else "未設定") +
                    "、画像解析許可=" + (if (enabled) "有効" else "無効"), 13f))
            }
            val status = text("未実行。保存済み画像を解析すると結果がここに表示されます。", 13f)
            val analyzeButton = Button(this).apply {
                text = "同一CP・キャラ生成関連を優先していいね数解析（最大10画面・API料金あり）"
                isEnabled = configured && enabled
                setOnClickListener {
                    isEnabled = false
                    scope.launch {
                        var saved = 0
                        var errors = 0
                        var empty = 0
                        val seen = mutableSetOf<String>()
                        val targets = (0 until (rows?.length() ?: 0)).mapNotNull { rows?.optJSONObject(it) }
                            .filter { it.optString("screenshot_uri").startsWith("content://") }
                            .sortedWith(compareByDescending<JSONObject> {
                                XResearchPriority.score(it.optString("query") + " " + it.optString("candidate_text"))
                            }.thenByDescending { it.optLong("created_at") })
                            .filter { seen.add(it.optString("screenshot_uri")) }.take(10)
                        status.text = "キャラクター生成に関連する検索語・候補を優先して " +
                            targets.size + " 画面解析します。"
                        if (targets.isEmpty()) {
                            status.text = "解析可能な保存画像がありません。"
                            isEnabled = true
                            return@launch
                        }
                        val selectedKey = settings.get("apiKey")
                        val selectedModel = settings.get("model")
                        fun current() = settings.get("autoVisionReview") == "true" &&
                            selectedKey == settings.get("apiKey") && selectedModel == settings.get("model")
                        for ((index, row) in targets.withIndex()) {
                            status.text = "画像解析中: " + (index + 1) + "/" + targets.size +
                                "、抽出 " + saved + " 件、失敗 " + errors + " 件"
                            try {
                                check(current())
                                val items = ResearchVisionReviewer(this@XResearchResultsActivity).extractLikes(
                                    selectedKey, selectedModel,
                                    row.optString("query"), row.optString("screenshot_uri"))
                                check(current())
                                if (items.length() == 0) empty++
                                saved += withContext(Dispatchers.IO) {
                                    ResearchEvidenceStore(this@XResearchResultsActivity).use {
                                        it.saveImageLikes(row.optString("query"), row.optString("screenshot_uri"), items)
                                    }
                                }
                            } catch (e: Exception) {
                                errors++
                                status.text = "画像解析を停止しました"
                                break
                            }
                        }
                        val result = (if (errors > 0) "画像解析停止: 新規 " else "画像解析完了: 新規 ") + saved + " 件、数値なし " + empty +
                            " 画面、エラー " + errors + " 画面"
                        showResults()
                        body.addView(text(result, 15f))
                        if (errors > 0) body.addView(text("画像対応モデル、API残高、保存画像の読み取りを確認してください。", 13f))
                    }
                }
            }
            body.addView(analyzeButton)
            body.addView(status)
            val imageLikes = ResearchEvidenceStore(this).use { it.imageLikes() }
            body.addView(text("画像から読み取ったいいね数: " + imageLikes.length() + " 件", 18f))
            body.addView(text("AI画像解析による推定値です。投稿との対応・数字は未検証です。", 12f))
            for (i in 0 until imageLikes.length()) {
                val item = imageLikes.optJSONObject(i) ?: continue
                body.addView(text("♡ " + item.optLong("likes") + "  [" + item.optString("query") + "]\n" +
                    item.optString("text"), 15f))
            }
            val total = rows?.length() ?: 0
            body.addView(text("保存済み画面証拠候補: $total 件", 18f))
            body.addView(text("※ 同一投稿の重複を含む可能性があります。", 12f))
            if (total == 0) body.addView(text("画面証拠候補はまだ保存されていません。"))
            // Newest evidence first. Avoid loading screenshot bitmaps into the UI.
            for (index in total - 1 downTo 0) {
                val row = rows?.optJSONObject(index) ?: continue
                val query = row.optString("query")
                val candidate = row.optString("candidate_text")
                val review = row.optString("image_review").takeIf { it != "null" && it.isNotBlank() }
                val likes = if (row.isNull("likes_estimate")) "未取得" else row.optLong("likes_estimate").toString()
                val label = "検索語: $query\nいいね数: $likes（未検証）" +
                    (if (review != null) "\n画像判定: $review" else "") +
                    "\n候補テキスト: $candidate"
                body.addView(text(label, 14f).apply {
                    setBackgroundColor(if (index % 2 == 0) 0xFFF1F2F5.toInt() else 0xFFFFFFFF.toInt())
                })
                val uri = row.optString("screenshot_uri")
                if (uri.startsWith("content://")) {
                    body.addView(Button(this).apply {
                        text = "保存スクリーンショットを見る"
                        setOnClickListener {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(uri), "image/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                })
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(this@XResearchResultsActivity,
                                    "画像を開けません: " + e.javaClass.simpleName,
                                    android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    })
                }
            }
            body.addView(text("いいね数付き候補（別保存）", 18f))
            body.addView(text(XResearchMemory(this).summarySaved()))
        } catch (e: Exception) {
            body.addView(text("保存データの読み込みに失敗しました: " + e.message.orEmpty().take(150)))
        }
    }
}
