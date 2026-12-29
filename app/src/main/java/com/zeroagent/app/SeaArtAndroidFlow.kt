package com.zeroagent.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * User-initiated, conservative Chrome/SeaArt UI automation.
 * No coordinate taps: an unknown UI leaves the workflow pending for inspection.
 */
class SeaArtAndroidFlow(private val service: AccessibilityService) {
    private val settings by lazy { LocalSettings(service) }
    private val irreversibleStep get() = SeaArtIrreversibleStep(
        readState = { settings.get("seaartPendingState") },
        persist = { writes -> settings.putAllDurably(*writes) },
        accept = { settings.put("seaartPendingState", it) }
    )
    private fun label(node: AccessibilityNodeInfo): String =
        listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).joinToString(" ").trim()

    private fun trace(message: String) {
        val time = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.JAPAN)
            .format(java.util.Date())
        val old = settings.get("seaartActionLog")
        settings.put("seaartActionLog", (old + time + " " + message + "\n").takeLast(12000))
    }

    suspend fun advance() {
        var state = settings.get("seaartPendingState")
        if (state !in SeaArtObservationPolicy.navigationStates) return
        val since = settings.get("seaartPendingSince").toLongOrNull() ?: 0L
        if (since <= 0 || System.currentTimeMillis() - since > 15 * 60_000L) {
            if (state in setOf("awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")) {
                settings.put("seaartLastError", "今回の画像または保存を確認できず時間切れです。自動再送は行いません")
                settings.put("seaartPendingState", "generation_result_unknown")
            } else {
                val prior = settings.get("seaartLastError")
                settings.put("seaartLastError", "SeaArt操作が時間切れです ($state): " + prior)
                settings.put("seaartPendingState", "")
            }
            return
        }
        // A return deadline is independent of Chrome events and accessibility-root availability.
        val run = settings.get("seaartPendingSince")
        fun stopReturn() {
            val reason = "創作画面への復帰を確認できません。SeaArtの創作画面を手動で確認してください。新たな生成は送信しません"
            settings.put("seaartLastError", reason)
            settings.put("seaartPendingState", "editor_return_failed")
            trace(reason)
        }
        fun returnStart(): Long {
            if (settings.get("seaartReturnRun") != run) {
                val now = System.currentTimeMillis()
                if (!settings.putAllDurably("seaartReturnRun" to run, "seaartReturnAt" to now.toString(),
                        "seaartReturnBackSent" to "")) return 0L
                return now
            }
            return settings.get("seaartReturnAt").toLongOrNull() ?: 0L
        }
        if (state in SeaArtNavigation.returnStates) {
            val started = returnStart()
            if (started <= 0L || System.currentTimeMillis() - started !in 0 until SeaArtNavigation.RETURN_LIMIT_MS) {
                stopReturn()
                return
            }
        }
        // No LoRA requested: this is a configuration decision, not a UI
        // interaction. Skip before accessing Chrome's accessibility root,
        // which can be null while the IME/keyboard is active.
        if (state == "awaiting_lora_menu" && settings.get("seaartPendingLora").isBlank()) {
            trace("LoRA unspecified; skip selector immediately and proceed to prompt")
            settings.put("seaartPendingState", "awaiting_editor")
            state = "awaiting_editor"
            // Continue in this pass if Chrome's editor is accessible.
        }
        val root = service.rootInActiveWindow ?: run { trace("rootInActiveWindow=null state=$state"); return }
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val resultNodes = mutableListOf<AccessibilityNodeInfo>()
        try {
            if (root.packageName?.toString() != "com.android.chrome") return
            val parents = mutableListOf<Int>()
            var complete = true
            fun walk(node: AccessibilityNodeInfo, depth: Int, parent: Int = -1) {
                if (depth > 40 || nodes.size >= 2500) {
                    complete = false
                    if (node !== root) node.recycle()
                    return
                }
                val index = nodes.size
                nodes.add(node)
                parents.add(parent)
                for (i in 0 until node.childCount) {
                    if (nodes.size >= 2500) { complete = false; break }
                    val child = node.getChild(i)
                    if (child == null) complete = false
                    else walk(child, depth + 1, index)
                }
            }
            walk(root, 0)
            if (nodes.none { label(it).contains("SeaArt", true) || label(it).contains("seaart.ai", true) }) { trace("SeaArt marker missing state=$state nodes=${nodes.size}"); return }

            // Credentials stay in Chrome. The pure gate sees only visibility and known markers.
            val decision = SeaArtAuthGate.evaluate(
                state = state,
                resumeState = settings.get("seaartResumeState"),
                nodes = nodes.asSequence().filter { it.isVisibleToUser }.map {
                    SeaArtAuthGate.VisibleNode(label(it), it.isPassword)
                }
            )
            when (decision) {
                is SeaArtAuthGate.Decision.Pause -> {
                    settings.put("seaartResumeState", decision.resumeState)
                    settings.put("seaartPendingState", SeaArtAuthGate.WAITING_STATE)
                    settings.put("seaartLastError", "SeaArtに手動でログインしてください。認証後に自動再開します")
                    trace("authentication required; paused")
                    return
                }
                is SeaArtAuthGate.Decision.Resume -> {
                    settings.put("seaartPendingState", decision.state)
                    settings.put("seaartResumeState", "")
                    settings.put("seaartLastError", "")
                    trace("authenticated UI detected; resuming")
                    return
                }
                SeaArtAuthGate.Decision.Wait -> return
                SeaArtAuthGate.Decision.Continue -> Unit
            }

            fun find(pattern: String): AccessibilityNodeInfo? {
                val regex = Regex(pattern, RegexOption.IGNORE_CASE)
                return nodes.firstOrNull { it.isVisibleToUser && regex.matches(label(it)) &&
                    (it.isClickable || it.parent?.isClickable == true) }
            }
            fun click(node: AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                var parent = node.parent
                repeat(4) {
                    if (parent == null) return false
                    if (parent!!.isClickable && parent!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                    parent = parent!!.parent
                }
                return false
            }
            fun clickOnce(node: AccessibilityNodeInfo?): Boolean {
                var target = node
                repeat(5) {
                    val current = target ?: return false
                    if (current.isVisibleToUser && current.isClickable) {
                        return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    target = current.parent
                }
                return false
            }
            fun type(node: AccessibilityNodeInfo?, value: String): Boolean {
                if (node == null || !node.isEditable || !node.isVisibleToUser || node.isPassword) return false
                return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                })
            }
            fun editable(): AccessibilityNodeInfo? = nodes.firstOrNull {
                it.isEditable && it.isVisibleToUser && !it.isPassword &&
                    !label(it).contains("検索または URL", true) &&
                    !label(it).contains("Search or type web address", true) &&
                    (it.text?.length ?: 0) < 3500
            }
            fun next(value: String) { trace("state $state -> $value"); settings.put("seaartPendingState", value) }

            val screenHeight = service.resources.displayMetrics.heightPixels
            fun inHeader(node: AccessibilityNodeInfo): Boolean {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                return node.isVisibleToUser && !bounds.isEmpty &&
                    bounds.centerY() in 0..(screenHeight * 0.26f).toInt()
            }
            // Chrome may truncate the address bar. The creation editor also exposes
            // a top model selector and image-generation controls; the home feed does not.
            val addresses = nodes.filter {
                it.isVisibleToUser && !it.isPassword && it.windowId == root.windowId &&
                    it.viewIdResourceName == "com.android.chrome:id/url_bar"
            }
            val address = addresses.singleOrNull()?.takeUnless { it.isFocused }?.text?.toString()
            val page = SeaArtNavigation.page(address)
            val urlConfirmed = page == SeaArtNavigation.Page.EDITOR
            if (page == SeaArtNavigation.Page.OTHER || addresses.size > 1 ||
                addresses.any { it.isFocused }) return
            val topModel = nodes.any { inHeader(it) &&
                Regex("(?i).*(GR-Illustrious|モデル|checkpoint|civedgemix|cityedgemix|model).*").matches(label(it)) }
            val editorControls = nodes.any { it.isVisibleToUser &&
                Regex("(?i).*(Img2Img|再編集|再生成|ライブラリ|アシスタント).*").matches(label(it)) }
            // In SeaArt's mobile editor, the model selector is in the top bar,
            // while creation controls appear below. Chrome's URL node may be
            // truncated, so require both independent visual landmarks.
            val editorConfirmed = topModel && editorControls
            val onCreatePage = SeaArtNavigation.editor(page, editorConfirmed)
            if (page == SeaArtNavigation.Page.DETAIL && state in SeaArtNavigation.detailRecoveryStates) {
                // One recovery per run. Never treat clicking a linked model card as application.
                if (settings.get("seaartReturnRun") == run) {
                    stopReturn()
                    return
                }
                val started = returnStart()
                if (started <= 0L) { stopReturn(); return }
                settings.put("seaartModelConfirmed", "")
                settings.put("seaartLastError", "モデル詳細ページへ移動しました。創作画面への復帰を確認します")
                settings.put("seaartPendingState", "awaiting_editor_return")
                state = "awaiting_editor_return"
                trace("confirmed Chrome detail address; begin bounded editor return")
            }
            if (state in SeaArtNavigation.returnStates) {
                val started = returnStart()
                when (SeaArtNavigation.recovery(page, onCreatePage,
                        settings.get("seaartReturnBackSent") == "yes", System.currentTimeMillis() - started)) {
                    SeaArtNavigation.ReturnStep.RESUME -> {
                        settings.put("seaartModelConfirmed", "")
                        settings.put("seaartLastError", "")
                        next("awaiting_model_verification")
                        trace("creation editor returned; rechecking requested model")
                    }
                    SeaArtNavigation.ReturnStep.BACK -> {
                        // Reserve before dispatch, including process death. No arbitrary link or repeated Back.
                        if (!settings.putAllDurably("seaartReturnBackSent" to "yes")) { stopReturn(); return }
                        val accepted = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                        trace("verified detail return Back accepted=$accepted; waiting for editor proof")
                    }
                    SeaArtNavigation.ReturnStep.WAIT -> Unit
                    SeaArtNavigation.ReturnStep.STOP -> stopReturn()
                }
                return
            }
            if (state in setOf("awaiting_create", "awaiting_create_navigation")) {
                trace("page check url=$urlConfirmed topModel=$topModel editorControls=$editorControls nodes=${nodes.size}")
            }
            fun tapCreateTab(): Boolean {
                val height = service.resources.displayMetrics.heightPixels
                val width = service.resources.displayMetrics.widthPixels
                // Search all visible nodes, including nested text/icon labels. Limit
                // matches to the bottom navigation region so the home composer
                // Create button is never selected.
                val tabs = nodes.mapNotNull { node ->
                    if (!node.isVisibleToUser) return@mapNotNull null
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (rect.isEmpty || rect.centerY() < height * 0.78f ||
                        rect.centerX() !in 0..width || rect.centerY() !in 0..height) return@mapNotNull null
                    val text = label(node)
                    val matches = Regex("(^|\\\\s)(創作|Create)(\\\\s|$)", RegexOption.IGNORE_CASE)
                        .containsMatchIn(text) || text.trim() in setOf("創作", "AI創作")
                    if (!matches) return@mapNotNull null
                    Triple(node, rect, text)
                }.sortedWith(compareByDescending<Triple<AccessibilityNodeInfo, Rect, String>> {
                    it.second.centerY()
                }.thenBy { it.second.width() * it.second.height() })
                trace("bottom Create candidates=${tabs.size} nodes=${nodes.size} capped=${nodes.size >= 2500} state=$state " +
                    "labels=${tabs.take(3).joinToString { it.third.take(60) }}")
                val chosen = tabs.firstOrNull()
                if (chosen == null) {
                    nodes.lastOrNull { it.isScrollable && it.isVisibleToUser }
                        ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    trace("bottom Create not found; attempted scroll backward")
                    settings.put("seaartLastError", "画面下の創作タブを探索中")
                    return false
                }
                trace("bottom Create bounds=${chosen.second.flattenToString()} label=${chosen.third.take(80)} clickable=${chosen.first.isClickable}")
                if (click(chosen.first)) { trace("ACTION_CLICK returned true (navigation unverified)"); return true }
                // Some Chrome web navigation elements expose no ACTION_CLICK. Use a
                // bounded gesture at the actual accessibility node, not a hardcoded coordinate.
                val rect = chosen.second
                val path = Path().apply { moveTo(rect.centerX().toFloat(), rect.centerY().toFloat()) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
                val dispatched = service.dispatchGesture(gesture, null, null)
                trace("fallback gesture dispatched=$dispatched (navigation unverified)")
                return dispatched
            }
            // The user may choose the checkpoint manually. The editor's top
            // model label is authoritative for this opt-in workflow; do not
            // click model result cards, which open /models/detail instead.
            val requestedModel = settings.get("seaartPendingModel").ifBlank { "GR-Illustrious 3in1" }
            // Chrome may expose the model title as separate accessibility
            // text nodes (e.g. "GR-Illustrious" and "3in1").
            val headerLabels = nodes.filter(::inHeader).map(::label)
                .filter { it.isNotBlank() }
            fun normalizeModel(value: String): String =
                value.lowercase(java.util.Locale.ROOT)
                    .replace(Regex("""[\s_\-]+"""), "")
            val expected = normalizeModel(requestedModel)
            val combinedHeader = normalizeModel(headerLabels.joinToString(" "))
            val modelInEditorHeader = onCreatePage && (
                headerLabels.any { normalizeModel(it).contains(expected) } ||
                    combinedHeader.contains(expected)
                )
            if (state == "awaiting_model_menu") {
                trace("model checkpoint check onCreatePage=$onCreatePage headerMatch=$modelInEditorHeader target=${requestedModel.take(70)} header=${headerLabels.filter { it.contains("model", true) || it.contains("モデル") || it.contains("illustrious", true) || it.contains("3in1", true) }.take(8).joinToString(" | ").take(260)}")
            }
            if (modelInEditorHeader && state in setOf(
                    "awaiting_create", "awaiting_create_navigation",
                    "awaiting_model_menu", "awaiting_model_choice",
                    "awaiting_model_choice_review", "awaiting_model_verification")) {
                trace("active model confirmed: " + requestedModel.take(70) +
                    "; continuing without reopening model selector")
                settings.put("seaartModelConfirmed", settings.get("seaartPendingSince"))
                settings.put("seaartLastError", "")
                state = if (settings.get("seaartPendingLora").isBlank()) {
                    trace("LoRA unspecified; proceeding directly to prompt")
                    "awaiting_editor"
                } else "awaiting_lora_menu"
                settings.put("seaartPendingState", state)
                // Continue within the same Chrome accessibility snapshot.
                // Waiting for another accessibility event can strand the run.
            } else if (onCreatePage && state in setOf("awaiting_create", "awaiting_create_navigation")) {
                trace("editor recovered, model not yet confirmed: $state -> awaiting_model_menu")
                state = "awaiting_model_menu"
                settings.put("seaartPendingState", state)
            }
            if (state == "awaiting_model_verification") {
                // Header confirmation above handles split model titles too.
                settings.put("seaartLastError", "復帰後の指定モデルを確認できません。創作画面で選択してください")
                next("awaiting_model_choice_review")
                return
            }
            val generationBusy = nodes.any { it.isVisibleToUser &&
                Regex("(?i)^(generating(?: image)?(?:\\.\\.\\.)?|画像を生成中|生成中|作成中)$").matches(label(it)) }
            val generationFailed = nodes.any { it.isVisibleToUser &&
                Regex("(?i)^(Generation failed|Image generation failed|画像生成に失敗しました|生成に失敗しました)$").matches(label(it)) }
            fun resultAsset(node: AccessibilityNodeInfo): SeaArtGenerationEvidence.Asset? =
                SeaArtGenerationEvidence.assetFromLabel(label(node))
            fun assetIds(key: String): Set<String> = settings.get(key).split(',').filter { it.isNotBlank() }.toSet()

            // No geometry-based identity. One named collection and a complete reported
            // grid are required; missing or virtualized rows do not qualify.
            fun observedResultGrid(): Pair<SeaArtGenerationEvidence.Grid,
                    List<Pair<AccessibilityNodeInfo, SeaArtGenerationEvidence.Asset?>>>? {
                val container = nodes.filter { it.isVisibleToUser && it.collectionInfo != null &&
                    Regex("(?i)^(Generation results|Generated images|生成結果|生成した画像)$").matches(label(it)) }
                    .singleOrNull() ?: return null
                val info = container.collectionInfo ?: return null
                val rows = info.rowCount
                val columns = info.columnCount
                if (rows !in 0..40 || columns !in 0..10 || (rows > 0 && columns == 0)) return null
                val expected = rows * columns
                val images = mutableListOf<Pair<AccessibilityNodeInfo, SeaArtGenerationEvidence.Asset?>>()
                var unknown = false
                var visits = 0
                fun collect(parent: AccessibilityNodeInfo, depth: Int) {
                    if (++visits > 500 || depth > 18) { unknown = true; return }
                    for (index in 0 until parent.childCount) {
                        val child = parent.getChild(index)
                        if (child == null) { unknown = true; continue }
                        resultNodes.add(child)
                        if (child.className?.toString()?.contains("Image", true) == true) {
                            if (!child.isVisibleToUser) unknown = true
                            else images.add(child to resultAsset(child))
                        } else collect(child, depth + 1)
                    }
                }
                collect(container, 0)
                return SeaArtGenerationEvidence.Grid(
                    label(container).lowercase(java.util.Locale.ROOT),
                    !unknown && images.size == expected, images.map { it.second }
                ) to images
            }

            val lora = settings.get("seaartPendingLora")
            fun currentRun(): Boolean {
                if (!SeaArtLora.active(since, System.currentTimeMillis(),
                        settings.get("seaartPendingState") == state &&
                        settings.get("seaartPendingSince") == run &&
                        settings.get("seaartPendingLora") == lora)) return false
                val latest = service.rootInActiveWindow ?: return false
                return try { latest == root && latest.windowId == root.windowId } finally {
                    if (latest !== root) latest.recycle()
                }
            }
            if (state in SeaArtLora.guarded && lora.isNotBlank()) {
                if (!currentRun()) return
                val key = "$run/$state"
                val attempt = if (settings.get("seaartLoraPhase") == key)
                    (settings.get("seaartLoraAttempts").toIntOrNull() ?: 0) + 1 else 1
                fun stopLora() {
                    if (!currentRun()) return
                    settings.put("seaartLastError", "指定LoRAの選択状態を確認できません。創作画面でモデルとLoRAを確認してください。生成は保留します")
                    next("lora_unverified")
                }
                val snapshot = if (!complete || page != SeaArtNavigation.Page.EDITOR) emptyList() else nodes.mapIndexed { index, n ->
                    val bounds = Rect()
                    n.getBoundsInScreen(bounds)
                    SeaArtLora.Node(
                        parents[index], if (n.isEditable && n.viewIdResourceName != "com.android.chrome:id/url_bar")
                            n.contentDescription?.toString().orEmpty() else if (n.viewIdResourceName == "com.android.chrome:id/url_bar")
                            n.text?.toString().orEmpty() else label(n),
                        usable = n.isVisibleToUser && n.isEnabled && !n.isPassword &&
                            n.windowId == root.windowId && !bounds.isEmpty &&
                            bounds.intersects(0, 0, service.resources.displayMetrics.widthPixels, screenHeight),
                        button = n.isClickable && n.className?.toString() == "android.widget.Button",
                        editable = n.isEditable, selected = n.isSelected || n.isChecked,
                        web = n.className?.toString() == "android.webkit.WebView",
                        address = n.viewIdResourceName == "com.android.chrome:id/url_bar",
                        focused = n.isFocused
                    )
                }
                // A modal may already be open after recovery. Use only the same
                // independently validated selector contract; never click a detail link.
                val step = SeaArtLora.decideAfterReturn(state, lora, snapshot, attempt, currentRun())
                when (step) {
                    SeaArtLora.Step.Stop -> { stopLora(); return }
                    SeaArtLora.Step.Wait -> {
                        settings.put("seaartLoraPhase", key)
                        settings.put("seaartLoraAttempts", attempt.toString())
                        settings.put("seaartLastError", "指定LoRAの選択画面または適用状態を確認中 ($attempt/${SeaArtLora.LIMIT})")
                        return
                    }
                    is SeaArtLora.Step.Click -> {
                        if (!currentRun()) return
                        // Reserve the next observation state before dispatch. A changed
                        // root after a successful click must not cause a second click.
                        if (!settings.putAllDurably("seaartPendingState" to step.acceptedState)) {
                            stopLora()
                            return
                        }
                        val accepted = nodes[step.index].performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        trace("LoRA control click accepted=$accepted; awaiting independent verification")
                        if (!accepted && settings.get("seaartPendingSince") == run &&
                            settings.get("seaartPendingState") == step.acceptedState) {
                            settings.put("seaartLastError", "LoRA選択操作を確認できません。生成を保留します")
                            settings.put("seaartPendingState", "lora_unverified")
                        }
                        return
                    }
                    SeaArtLora.Step.Verified -> {
                        if (!currentRun() || !modelInEditorHeader) { stopLora(); return }
                        settings.put("seaartLastError", "")
                        if (state in setOf(SeaArtLora.MENU, SeaArtLora.CHOICE, SeaArtLora.VERIFY)) {
                            next(SeaArtLora.EDITOR)
                            return
                        }
                    }
                    SeaArtLora.Step.Skip -> return
                }
            }

            when (state) {
                "awaiting_create" -> {
                    if (onCreatePage) {
                        trace("creation editor confirmed; proceeding to model selection")
                        settings.put("seaartLastError", "")
                        next("awaiting_model_menu")
                    } else if (tapCreateTab()) {
                        settings.put("seaartCreateTapAt", System.currentTimeMillis().toString())
                        next("awaiting_create_navigation")
                    } else {
                        settings.put("seaartLastError", "創作タブが画面下部で見つかりません")
                    }
                }
                "awaiting_create_navigation" -> {
                    if (onCreatePage) {
                        trace("creation editor confirmed after bottom tab; proceeding to model selection")
                        settings.put("seaartLastError", "")
                        next("awaiting_model_menu")
                    } else {
                        val tapAt = settings.get("seaartCreateTapAt").toLongOrNull() ?: 0L
                        if (System.currentTimeMillis() - tapAt > 6000L) {
                            trace("navigation timeout after bottom Create tap")
                            settings.put("seaartLastError", "創作クリック後も画面遷移を確認できません")
                            next("awaiting_create")
                        }
                    }
                }
                "awaiting_model_menu" -> {
                    if (!onCreatePage) { trace("model selection waiting for editor"); return }
                    if (modelInEditorHeader && settings.get("seaartPendingLora").isBlank()) {
                        trace("matching model already active; no selector click needed")
                        settings.put("seaartModelConfirmed", settings.get("seaartPendingSince"))
                        next("awaiting_editor")
                        return
                    }
                    val target = settings.get("seaartPendingModel").ifBlank { "GR-Illustrious 3in1" }
                    // The header text alone does not prove that this run explicitly
                    // selected the desired checkpoint. Open the selector once per run.
                    val confirmed = settings.get("seaartModelConfirmed") == settings.get("seaartPendingSince")
                    if (confirmed) {
                        trace("model selection confirmed for this run: ${target.take(60)}")
                        next("awaiting_lora_menu")
                    } else {
                        val selector = nodes.firstOrNull { inHeader(it) &&
                            label(it).contains(target, true) } ?: nodes.firstOrNull { inHeader(it) &&
                            Regex("(?i).*(モデル|model|checkpoint|civedgemix|cityedgemix|illustrious).*").matches(label(it))
                        }
                        if (click(selector)) {
                            trace("opened model selector label=${selector?.let { label(it).take(80) }}")
                            next("awaiting_model_choice")
                        } else {
                            trace("model selector not clickable; header candidates=" +
                                nodes.filter { inHeader(it) && Regex("(?i).*(モデル|model|illustrious).*").matches(label(it)) }
                                    .take(4).joinToString { label(it).take(60) })
                        }
                    }
                }
                "awaiting_model_choice" -> {
                    val model = settings.get("seaartPendingModel").ifBlank { "GR-Illustrious 3in1" }
                    // A text match may be a navigation link to /models/detail, not
                    // a selector. Never click arbitrary model-name cards.
                    val choices = nodes.filter { it.isVisibleToUser && label(it).contains(model, true) && !inHeader(it) }
                    trace("model menu candidates=${choices.size}; refusing ambiguous model-name link")
                    settings.put("seaartLastError", "モデル候補が詳細ページへのリンクの可能性があります。選択操作を保留")
                    next("awaiting_model_choice_review")
                }
                "awaiting_model_choice_review" -> {
                    // Keep checking the editor header for a user-selected model.
                    trace("waiting for manual model selection in creation editor")
                    return
                }
                SeaArtLora.MENU, SeaArtLora.CHOICE, SeaArtLora.VERIFY -> next(SeaArtLora.EDITOR)
                "awaiting_editor" -> {
                    val prompt = settings.get("seaartPendingPrompt")
                    if (prompt.length !in 20..3500) { next("invalid_prompt"); return }
                    fun isPromptField(node: AccessibilityNodeInfo): Boolean {
                        if (!node.isVisibleToUser || node.isPassword) return false
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        if (rect.top < 120 || rect.height() < 30 || rect.width() < 120) return false
                        val description = label(node)
                        if (Regex("(?i).*(search|検索|url|アドレス|address|lora|model|モデル).*").matches(description)) return false
                        return node.isEditable
                    }
                    // On SeaArt mobile, the compact bottom prompt bar is not
                    // editable until it is tapped once to open the composer.
                    val candidates = nodes.filter(::isPromptField)
                    val width = service.resources.displayMetrics.widthPixels
                    val composerBar = nodes.filter { node ->
                        if (!node.isVisibleToUser || node.isEditable) return@filter false
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        val text = label(node)
                        rect.centerY() > screenHeight * 0.72f &&
                            rect.centerX() > width * 0.25f &&
                            rect.width() > width * 0.25f &&
                            (text.contains("画像") || text.contains("プロンプト") ||
                                text.contains("prompt", true) || text.length > 25)
                    }.minByOrNull { node ->
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        // Prefer actual composer controls over zero-height
                        // accessibility text fragments.
                        (if (rect.height() >= 30) 0 else 100000000) +
                            rect.width() * rect.height()
                    }
                    val lastTap = settings.get("seaartComposerTapAt").toLongOrNull() ?: 0L
                    if (SeaArtObservationPolicy.shouldOpenComposer(candidates.size) && composerBar != null &&
                        System.currentTimeMillis() - lastTap > 1800L) {
                        val rect = Rect()
                        composerBar.getBoundsInScreen(rect)
                        // SeaArt sometimes exposes a text node with height=0
                        // at the very bottom of the viewport. Never tap that
                        // zero-height coordinate; use a valid clickable parent
                        // or a bounded point above the navigation bar.
                        var tapRect = Rect(rect)
                        var parent = composerBar.parent
                        repeat(4) {
                            if (tapRect.height() >= 30) return@repeat
                            val parentRect = Rect()
                            parent?.getBoundsInScreen(parentRect)
                            if (parentRect.height() >= 30 && parentRect.width() > width * 0.25f) {
                                tapRect = parentRect
                            }
                            parent = parent?.parent
                        }
                        val tapX = (tapRect.left + tapRect.width() * 0.55f)
                            .coerceIn(width * 0.25f, width * 0.85f)
                        val tapY = if (tapRect.height() >= 30 && tapRect.centerY() < screenHeight - 60)
                            tapRect.centerY().toFloat()
                        else (screenHeight * 0.90f).coerceAtMost(screenHeight - 100f)
                        // Try the semantic clickable container first. A
                        // gesture can be intercepted by Chrome or overlays.
                        var clickable: AccessibilityNodeInfo? = composerBar
                        repeat(5) {
                            if (clickable?.isClickable == true) return@repeat
                            clickable = clickable?.parent
                        }
                        if (clickable?.isClickable == true) {
                            val clicked = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                            trace("compact composer parent ACTION_CLICK=$clicked")
                            if (clicked) {
                                settings.put("seaartComposerTapAt", System.currentTimeMillis().toString())
                                return
                            }
                        }
                        val path = Path().apply { moveTo(tapX, tapY) }
                        val gesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
                            .build()
                        val tapped = service.dispatchGesture(gesture, null, null)
                        trace("compact composer 350ms tap dispatched=$tapped original=${rect.flattenToString()} target=${tapRect.flattenToString()} point=$tapX,$tapY")
                        if (tapped) {
                            settings.put("seaartComposerTapAt", System.currentTimeMillis().toString())
                            return
                        }
                    }
                    val promptNode = candidates.maxByOrNull { node ->
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        val value = node.text?.toString().orEmpty()
                        (if (rect.centerY() > screenHeight * 0.52f) 100000 else 0) +
                            (if (label(node).contains("prompt", true) ||
                                label(node).contains("プロンプト") ||
                                label(node).contains("何を創造")) 100000 else 0) +
                            (if (value.isNotBlank()) 10000 else 0) + rect.width()
                    }
                    fun matchesPrompt(value: String): Boolean {
                        val normalized = value.trim()
                        return normalized == prompt.trim() ||
                            (prompt.length >= 80 && normalized.length >= 60 &&
                                normalized.startsWith(prompt.take(60)) &&
                                (normalized.length >= prompt.length || normalized.endsWith("…")))
                    }
                    if (promptNode == null) {
                        settings.put("seaartLastError", "プロンプトの入力欄を確認できません")
                        trace("prompt field missing; visible editable candidates=0")
                        return
                    }
                    val current = promptNode.text?.toString().orEmpty()
                    if (matchesPrompt(current)) {
                        settings.put("seaartLastError", "")
                        trace("prompt already visible in composer; proceed")
                        next("awaiting_generate")
                        return
                    }
                    // Contenteditable fields in Chrome sometimes reject SET_TEXT
                    // until focused. Never type into the address/search bar.
                    val focusTapAt = settings.get("seaartPromptFocusTapAt").toLongOrNull() ?: 0L
                    if (SeaArtObservationPolicy.shouldTapPromptForFocus(promptNode.isFocused, focusTapAt, System.currentTimeMillis())) {
                        val tapped = click(promptNode)
                        trace("prompt editable tap=$tapped; waiting for focus")
                        if (tapped) {
                            settings.put("seaartPromptFocusTapAt", System.currentTimeMillis().toString())
                            return
                        }
                    }
                    promptNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val entered = type(promptNode, prompt)
                    trace("prompt SET_TEXT=$entered currentLength=${current.length} targetLength=${prompt.length}")
                    if (entered) {
                        settings.put("seaartLastError", "")
                        next("awaiting_prompt_confirmation")
                    } else {
                        settings.put("seaartLastError", "プロンプト入力を受け付けません。入力欄を再確認中")
                        click(promptNode)
                        trace("prompt field focused for retry")
                    }
                }
                "awaiting_prompt_confirmation" -> {
                    val prompt = settings.get("seaartPendingPrompt")
                    val verified = nodes.any { node ->
                        if (!node.isEditable || !node.isVisibleToUser || node.isPassword) false
                        else {
                            val value = node.text?.toString()?.trim().orEmpty()
                            value == prompt.trim() ||
                                (prompt.length >= 80 && value.length >= 60 &&
                                    value.startsWith(prompt.take(60)) &&
                                    (value.length >= prompt.length || value.endsWith("…")))
                        }
                    }
                    if (verified && prompt.isNotBlank()) {
                        settings.put("seaartLastError", "")
                        trace("prompt confirmed in composer")
                        next("awaiting_generate")
                    } else {
                        settings.put("seaartLastError", "入力したプロンプトを確認できません。生成せず再確認中")
                        trace("prompt not confirmed in accessibility tree; retry editor without generating")
                        next("awaiting_editor")
                    }
                }
                "awaiting_generate" -> {
                    // The purple SeaArt generate control is often rendered as
                    // "x 1 ⚡ 32.4" rather than a button named "生成".
                    // Restrict matching to the lower composer, not result cards.
                    val width = service.resources.displayMetrics.widthPixels
                    fun generateBounds(node: AccessibilityNodeInfo): Rect {
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        return rect
                    }
                    fun inGenerateArea(node: AccessibilityNodeInfo): Boolean {
                        if (!node.isVisibleToUser || node.isEditable) return false
                        val rect = generateBounds(node)
                        return !rect.isEmpty && rect.centerY() > screenHeight * 0.40f &&
                            rect.centerX() > width * 0.45f && rect.left >= 0 &&
                            rect.top >= 0 && rect.width() >= 20 && rect.height() >= 20
                    }
                    // Credit cost varies with model, plan and settings.
                    // Prefer a visible xN + lightning/credit label without
                    // depending on any fixed number or decimal value.
                    val creditPattern = Regex("""(?is).*(?:[x×Ｘ]\s*\d+.*(?:⚡|クレジット|credits?|\d+[.,]\d+)|(?:⚡|クレジット|credits?)\s*\d+.*[x×Ｘ]\s*\d+).*""")
                    val namedPattern = Regex("(?i).*(生成する|今すぐ生成|generate|start generating).*")
                    val labeled = nodes.filter(::inGenerateArea).filter { node ->
                        val value = label(node)
                        creditPattern.matches(value) || namedPattern.matches(value)
                    }
                    // Accessibility does not expose the actual purple fill
                    // color. If the text is missing, choose only a unique
                    // compact clickable control in the lower-right composer.
                    val fallback = nodes.filter(::inGenerateArea).filter { node ->
                        val rect = generateBounds(node)
                        val value = label(node)
                        val isControl = node.isClickable || node.parent?.isClickable == true
                        val compact = rect.width() in (width * 0.12f).toInt()..(width * 0.62f).toInt() &&
                            rect.height() in 28..(screenHeight * 0.13f).toInt()
                        val unrelated = Regex("(?i).*(download|ダウンロード|戻る|back|share|共有|lora|モデル|設定|メニュー|閉じる|cancel|キャンセル).*").matches(value)
                        isControl && compact && !unrelated
                    }.distinctBy { generateBounds(it).flattenToString() }
                    // SeaArt can expose "x 1" and "⚡ 32.4" as
                    // separate accessibility nodes inside one purple button.
                    // Group adjacent text fragments rather than requiring one
                    // node to contain the entire credit label.
                    val fragments = nodes.filter(::inGenerateArea)
                    val multiplier = Regex("""(?i).*?[x×Ｘ]\s*\d+.*""")
                    val lightning = Regex(""".*(?:⚡|クレジット|credits?).*""", RegexOption.IGNORE_CASE)
                    val paired = fragments.filter { multiplier.matches(label(it)) }
                        .flatMap { countNode ->
                            val countRect = generateBounds(countNode)
                            fragments.filter { priceNode ->
                                val priceRect = generateBounds(priceNode)
                                lightning.matches(label(priceNode)) &&
                                    kotlin.math.abs(countRect.centerY() - priceRect.centerY()) <
                                        kotlin.math.max(countRect.height(), priceRect.height()) * 2 + 32 &&
                                    kotlin.math.abs(countRect.centerX() - priceRect.centerX()) < width * 0.5f
                            }.map { priceNode ->
                                val combined = Rect(generateBounds(countNode))
                                combined.union(generateBounds(priceNode))
                                combined
                            }
                        }.filter { it.width() < width * 0.65f }
                    // A single credit label may be a narrow text fragment,
                    // but the full clickable button is its nearest ancestor.
                    val credited = labeled.map { node ->
                        var candidate = node
                        repeat(4) {
                            val parent = candidate.parent
                            if (parent != null && !candidate.isClickable) candidate = parent
                        }
                        candidate
                    }.filter(::inGenerateArea)
                    val generate = credited.minByOrNull { node ->
                        val rect = generateBounds(node)
                        rect.width() * rect.height()
                    } ?: labeled.minByOrNull { node ->
                        val rect = generateBounds(node)
                        rect.width() * rect.height()
                    }
                    val pairedBounds = if (generate == null && paired.distinctBy { it.flattenToString() }.size == 1) paired.first() else null
                    trace("generate scan labeled=${labeled.size} fallback=${fallback.size} paired=${paired.size} samples=" +
                        fragments.map(::label).filter { it.contains("⚡") || it.contains("32.") ||
                            it.contains("x1", true) || it.contains("x 1", true) }.distinct().take(6).joinToString(" | ").take(200))
                    if (generate == null && pairedBounds == null) {
                        // The compact bar can hide the purple generate button.
                        // Open the prompt composer before trying again, rather
                        // than mistaking the round up-arrow for Generate.
                        val now = System.currentTimeMillis()
                        val last = settings.get("seaartGenerateComposerTapAt").toLongOrNull() ?: 0L
                        val promptBar = nodes.filter { node ->
                            val rect = generateBounds(node)
                            node.isVisibleToUser && !node.isEditable &&
                                rect.centerY() > screenHeight * 0.72f &&
                                rect.width() > width * 0.25f &&
                                (label(node).contains("画像") ||
                                    label(node).contains("prompt", true) ||
                                    label(node).contains("プロンプト"))
                        }.firstOrNull()
                        if (promptBar != null && now - last > 2500L) {
                            val rect = generateBounds(promptBar)
                            val x = (rect.left + rect.width() * 0.65f).coerceIn(width * 0.3f, width * 0.85f)
                            val y = if (rect.height() >= 30 && rect.centerY() < screenHeight - 60)
                                rect.centerY().toFloat()
                            else (screenHeight * 0.90f).coerceAtMost(screenHeight - 100f)
                            val path = Path().apply { moveTo(x, y) }
                            val dispatched = service.dispatchGesture(
                                GestureDescription.Builder()
                                    .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
                                    .build(), null, null)
                            trace("generate hidden; opening composer tap=$dispatched at=$x,$y")
                            if (dispatched) settings.put("seaartGenerateComposerTapAt", now.toString())
                        } else trace("generate not found: labeled=${labeled.size} fallback=${fallback.size} composer=${promptBar != null}")
                        return
                    }
                    if (!onCreatePage || generationBusy) {
                        settings.put("seaartLastError", if (!onCreatePage) "画像創作画面を確認できません" else "SeaArtの生成処理が終了するのを待っています")
                        return
                    }
                    val observed = observedResultGrid()
                    val baseline = SeaArtGenerationEvidence.baseline(observed?.first)
                    if (observed == null || baseline == null) {
                        val reason = "生成前の結果一覧を識別できません。誤保存防止のため自動生成を保留します"
                        if (settings.get("seaartLastError") != reason) trace(reason)
                        settings.put("seaartLastError", reason)
                        return
                    }
                    if (lora.isNotBlank() && !currentRun()) return
                    val submitBounds = pairedBounds ?: generate?.let(::generateBounds) ?: return
                    // Persist intent before dispatch: an interruption must not retry the submission.
                    val accepted = irreversibleStep.run(
                            setOf("awaiting_generate"), "generation_submission_unknown",
                            "awaiting_download",
                            "seaartGenerationBaseline" to baseline.joinToString(","),
                            "seaartGenerationScope" to observed.first.scope,
                            "seaartGenerationSawBusy" to "",
                            "seaartRequestedAssetIds" to "",
                            "seaartSelectedAssetId" to "",
                            "seaartExpectedDownloadName" to "",
                            "seaartImportReservation" to "",
                            "seaartPendingSince" to System.currentTimeMillis().toString()
                    ) { if (pairedBounds != null) {
                        val path = Path().apply { moveTo(submitBounds.centerX().toFloat(), submitBounds.centerY().toFloat()) }
                        service.dispatchGesture(GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(path, 0, 120)).build(), null, null)
                    } else clickOnce(generate) }
                    if (accepted == null) return
                    if (accepted) settings.put("seaartLastError", "")
                    trace("generate action accepted=$accepted; not yet verified")
                    if (!accepted) settings.put("seaartLastError", "生成操作の結果が不明です。自動再送は行いません")
                }
                "awaiting_download" -> {
                    val expectedScope = settings.get("seaartGenerationScope")
                    if (expectedScope.isBlank()) {
                        settings.put("seaartLastError", "生成前の記録がないため今回の画像を確認できません")
                        next("generation_result_unknown")
                        return
                    }
                    if (!onCreatePage) return
                    if (generationBusy) settings.put("seaartGenerationSawBusy", "yes")
                    val observed = observedResultGrid()
                    val result = SeaArtGenerationEvidence.evaluate(
                        before = assetIds("seaartGenerationBaseline"), expectedScope = expectedScope,
                        current = observed?.first, sawBusy = settings.get("seaartGenerationSawBusy") == "yes",
                        busy = generationBusy, failed = generationFailed, expired = false,
                        alreadyRequested = assetIds("seaartRequestedAssetIds")
                    )
                    if (result.status == SeaArtGenerationEvidence.Status.FAILED) {
                        settings.put("seaartLastError", "画像生成の失敗表示を検出しました。自動再送は行いません")
                        next("generation_failed")
                        return
                    }
                    val asset = SeaArtGenerationEvidence.uniqueDownloadCandidate(result, observed?.first) ?: return
                    val thumbnail = observed?.second?.firstOrNull { it.second?.id == asset.id }?.first ?: return
                    if (!settings.putAllDurably(
                            "seaartSelectedAssetId" to asset.id,
                            "seaartExpectedDownloadName" to asset.fileName,
                            "seaartPendingState" to "awaiting_download_detail"
                        )) return
                    trace("observed fresh result identity after generation progress")
                    if (!click(thumbnail)) {
                        settings.put("seaartLastError", "確認済み画像の詳細を開けません。手動で確認してください")
                        next("download_result_unknown")
                    }
                }
                "awaiting_download_detail", "awaiting_image_download_menu" -> {
                    val selectedId = settings.get("seaartSelectedAssetId")
                    if (selectedId.isBlank() || selectedId in assetIds("seaartRequestedAssetIds")) return
                    val verifiedImage = nodes.filter { node ->
                        val rect = Rect().also(node::getBoundsInScreen)
                        node.isVisibleToUser && node.className?.toString()?.contains("Image", true) == true &&
                            rect.width() > service.resources.displayMetrics.widthPixels * 0.60f &&
                            rect.height() > screenHeight * 0.25f && resultAsset(node)?.id == selectedId
                    }.singleOrNull() ?: return
                    val downloadButtons = nodes.filter {
                        it.isVisibleToUser && (it.isClickable || it.parent?.isClickable == true) &&
                            Regex("(?i)^(ダウンロード|画像をダウンロード|Download|Download image|Save image)$").matches(label(it))
                    }
                    val download = downloadButtons.singleOrNull()
                    if (download != null) {
                        val requested = assetIds("seaartRequestedAssetIds") + selectedId
                        val accepted = irreversibleStep.run(
                                setOf("awaiting_download_detail", "awaiting_image_download_menu"),
                                "download_intent_unknown", "download_requested",
                                "seaartRequestedAssetIds" to requested.joinToString(","),
                                "seaartDownloadIntentAt" to System.currentTimeMillis().toString(),
                                "seaartImportReservation" to ""
                        ) { clickOnce(download) } ?: return
                        if (accepted) trace("download action accepted; waiting for matching saved file")
                        else settings.put("seaartLastError", "ダウンロード操作の結果が不明です。自動再試行は行いません")
                        return
                    }
                    if (downloadButtons.isNotEmpty() || state != "awaiting_download_detail") return
                    val rect = Rect().also(verifiedImage::getBoundsInScreen)
                    val path = Path().apply { moveTo(rect.centerX().toFloat(), rect.centerY().toFloat()) }
                    val sent = service.dispatchGesture(
                        GestureDescription.Builder().addStroke(
                            GestureDescription.StrokeDescription(path, 0, 850)
                        ).build(), null, null)
                    if (sent) next("awaiting_image_download_menu")
                }
            }
        } finally {
            resultNodes.forEach { it.recycle() }
            nodes.asReversed().forEach { if (it !== root) it.recycle() }
            root.recycle()
        }
    }
}
