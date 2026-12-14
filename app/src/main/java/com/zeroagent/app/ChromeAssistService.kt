package com.zeroagent.app

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import android.graphics.Path
import android.accessibilityservice.GestureDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import android.widget.CheckBox
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.widget.EditText
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ChromeAssistService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var message: TextView? = null
    private var approve: Button? = null
    private var pending = false
    private var chromeActive = false
    private var browserTransitionToken = 0
    private var seaartFlowBusy = false
    private var seaartImportPolling = false
    private var seaartNavigationPolling = false
    private var floatingDismissed = false
    private var browserConsentShown = false
    private var demonstrating = false
    private var demoSteps = JSONArray()
    private var demoGoal = ""
    private var demoLastEventAt = 0L
    private var consentPanel: LinearLayout? = null
    private var autoRunning = false
    private var runToken = 0
    private var stepsRemaining = 0
    private val recentActions = mutableSetOf<String>()
    private var recoveryAttempts = 0
    private val maxRecoveryAttempts = 3
    private var runGoal = ""
    private var runKey = ""
    private var runModel = ""
    private var nodes = emptyList<AccessibilityNodeInfo>()
    private var nodeLabels = emptyList<String>()
    private var candidateBounds = emptyList<android.graphics.Rect>()
    private var proposedIndex: Int? = null
    private var proposedAction: BrowserAction? = null
    private var objectiveInput: EditText? = null
    // Browser and native X screens are supported only while they are foreground.
    private val supportedPackages = setOf(
        "com.android.chrome", "com.microsoft.emmx", "org.mozilla.firefox",
        "com.brave.browser", "com.sec.android.app.sbrowser", "com.opera.browser",
        "com.twitter.android"
    )
    private fun isSupportedScreen(pkg: String?): Boolean = pkg in supportedPackages

    private val xResearchMemory by lazy { XResearchMemory(this) }
    private val researchEvidenceStore by lazy { ResearchEvidenceStore(this) }
    private var xResearchActive = false
    private var xResearchToken = 0
    private var activeXLog: XResearchLog? = null
    private var showXResearchPanel: (() -> Unit)? = null
    private var minimizeForResearch: (() -> Unit)? = null

    private val researchQueryStore by lazy { ResearchQueryStore(this) }

    private fun xSearchTerm(): String = xSearchTerms().firstOrNull().orEmpty()

    /** Parse a user instruction into search subjects; never search a URL or an imperative. */
    private fun xSearchTerms(): List<String> {
        val objective = objectiveInput?.text?.toString().orEmpty()
            .ifBlank { LocalSettings(this).get("objective") }.trim().take(500)
        if (objective.isBlank()) return emptyList()

        val subject = objective
            .replace(Regex("""(?i)(?:https?://)?(?:www\.)?(?:x\.com|twitter\.com)(?:/\S*)?"""), " ")
            .replace(Regex("""(?i)\b(?:https?://|www\.)\S+"""), " ")
            .replace(Regex("""[、。,.!！?？\n\r]"""), " ")
            .replace(Regex("""(?:市場調査|調査|検索|分析|探して|探す|調べて|調べる|投稿|制作|作成)(?:を)?(?:して|する|してください)?"""), " ")
            .replace(Regex("""(?:してください|してほしい|して|する|お願い|について|に関して)"""), " ")
            .trim()
        val segments = subject.split(Regex("""(?:の|と|及び|および|\s+|で|を|は|が|に)"""))
            .map { it.trim() }
            .filter { it.length in 2..40 && !it.contains("://") && !it.contains(".com") }
            .distinct().take(5)
        if (segments.isEmpty()) return emptyList()
        val pairs = segments.indices.flatMap { i ->
            (i + 1 until segments.size).map { j -> segments[i] + " " + segments[j] }
        }
        val queries = (segments + pairs).distinct()
            .sortedWith(compareByDescending<String> { XResearchPriority.score(it) })
            .take(12)
        // Recompute on every run: older persisted phrases may contain malformed URL fragments.
        researchQueryStore.replace(objective, queries)
        return queries
    }

    private fun xNodes(includePasswordMarkers: Boolean = false, requireComplete: Boolean = false): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() != "com.twitter.android") { root.recycle(); return emptyList() }
        val found = mutableListOf<AccessibilityNodeInfo>()
        var incomplete = false
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (!node.isVisibleToUser) return
            if (depth > 20 || found.size >= 180) {
                incomplete = true
                return
            }
            if ((includePasswordMarkers && node.isPassword && node.isVisibleToUser) ||
                (!node.isPassword && (node.viewIdResourceName != null || node.isClickable || node.isEditable || node.text != null || node.contentDescription != null)))
                found.add(AccessibilityNodeInfo.obtain(node))
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child == null) {
                    incomplete = true
                    continue
                }
                visit(child, depth + 1)
                child.recycle()
            }
        }
        visit(root, 0)
        root.recycle()
        if (requireComplete && incomplete) {
            found.forEach { it.recycle() }
            return emptyList()
        }
        return found
    }

    private fun xLabel(n: AccessibilityNodeInfo) =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" ").trim()

    private inline fun <T> withXSearchNodes(requireComplete: Boolean = false, read: (List<AccessibilityNodeInfo>, List<XSearchEvidence.Node>) -> T): T {
        val items = xNodes(includePasswordMarkers = true, requireComplete = requireComplete)
        return try {
            read(items, items.map { node ->
                if (node.isPassword) XSearchEvidence.Node(password = true)
                else XSearchEvidence.Node(
                    resourceId = node.viewIdResourceName.orEmpty(),
                    hint = node.hintText?.toString().orEmpty(),
                    text = node.text?.toString().orEmpty(),
                    description = node.contentDescription?.toString().orEmpty(),
                    visible = node.isVisibleToUser, editable = node.isEditable,
                    focused = node.isFocused, clickable = node.isClickable, enabled = node.isEnabled
                )
            })
        } finally { items.forEach { it.recycle() } }
    }

    private var xResultSession: XResultSession? = null

    private fun <T : Any> readXWindow(query: String, read: (XResultRecovery.Signal, AccessibilityNodeInfo, List<AccessibilityNodeInfo>) -> T): T? {
        val session = xResultSession ?: return null
        val window = session.window.id
        val root = rootInActiveWindow ?: run { session.stop(); return null }
        return try {
            if (!XResultWindow.owns(root, window) || lastXWindowEvent != session.window) {
                session.stop(XResultRecovery.Signal.WRONG_WINDOW)
                return null
            }
            XResultWindow.read(root, window, current = {
                val now = rootInActiveWindow
                now != null && try {
                    session === xResultSession && now == root && XResultWindow.owns(now, window)
                } finally { now.recycle() }
            }) { items, nodes -> read(session.observe(query, nodes), root, items) }
                ?: run { session.stop(); null }
        } finally { root.recycle() }
    }

    private fun xSearchObservation(query: String): XResultRecovery.Signal =
        readXWindow(query) { signal, _, _ -> signal } ?: xResultSession?.stop() ?: XResultRecovery.Signal.BLOCKED

    private fun xResultDestination(query: String): XSearchEvidence.Destination =
        when (xSearchObservation(query)) {
            XResultRecovery.Signal.RESULTS -> XSearchEvidence.Destination.RESULTS
            XResultRecovery.Signal.EMPTY -> XSearchEvidence.Destination.EMPTY
            else -> XSearchEvidence.Destination.UNCONFIRMED
        }

    private fun <T : Any> onXResults(query: String, read: (AccessibilityNodeInfo, List<AccessibilityNodeInfo>) -> T): T? {
        var result: T? = null
        readXWindow(query) { signal, root, items ->
            if (signal == XResultRecovery.Signal.RESULTS) result = read(root, items)
            Unit
        }
        return result
    }

    private fun xClickSearch(isActive: () -> Boolean): Boolean = withXSearchNodes(requireComplete = true) { items, nodes ->
        if (XSearchEvidence.inputScreen(nodes) != XSearchNavigation.Screen.OTHER_X) return@withXSearchNodes false
        val entry = items[XSearchEvidence.searchEntry(nodes) ?: return@withXSearchNodes false]
        xIsForeground(entry.windowId) && isActive() && entry.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun xIsForeground(windowId: Int? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            root.packageName?.toString() == "com.twitter.android" && (windowId == null || root.windowId == windowId)
        } finally { root.recycle() }
    }

    // Bind the first observed editor to this query without retaining a recycled node.
    private inner class XSearchSession(val query: String, val active: () -> Boolean) {
        private var target: Pair<Int, String>? = null
        private var boundGeneration = -1L

        fun matches(field: AccessibilityNodeInfo): Boolean {
            val identity = field.windowId to (field.viewIdResourceName ?: field.hintText?.toString().orEmpty())
            if (target == null) {
                target = identity
                boundGeneration = xWindowGeneration
            }
            return boundGeneration == xWindowGeneration && identity == target && field.packageName?.toString() == "com.twitter.android" &&
                xIsForeground(field.windowId) && active()
        }
    }

    private suspend fun xPrepareSearch(previousQuery: String?, session: XSearchSession): XSearchNavigation.Outcome {
        var requested = false
        return XSearchNavigation.prepare(
            isActive = session.active,
            screen = {
                withXSearchNodes(requireComplete = true) { items, nodes ->
                    if (XSearchEvidence.blockedResult(nodes) ||
                        (XSearchEvidence.hasMarker(nodes) && (previousQuery == null || previousQuery == session.query ||
                            XSearchEvidence.destination(nodes, previousQuery) == XSearchEvidence.Destination.UNCONFIRMED)))
                        return@withXSearchNodes XSearchNavigation.Screen.STOP
                    val state = XSearchEvidence.inputScreen(nodes)
                    if (state == XSearchNavigation.Screen.WAIT_FOCUS || state == XSearchNavigation.Screen.EDITABLE) {
                        val field = items[requireNotNull(XSearchEvidence.searchField(nodes))]
                        if (!session.matches(field)) return@withXSearchNodes XSearchNavigation.Screen.STOP
                        if (state == XSearchNavigation.Screen.WAIT_FOCUS && !requested) {
                            requested = true
                            // Only a later observation can establish input focus.
                            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        }
                    }
                    if (state == XSearchNavigation.Screen.OTHER_X && previousQuery != null &&
                        XSearchEvidence.destination(nodes, previousQuery) == XSearchEvidence.Destination.RESULTS)
                        XSearchNavigation.Screen.PREVIOUS_RESULTS
                    else state
                }
            },
            click = { xClickSearch(session.active) },
            back = {
                session.active() && xIsForeground() &&
                    previousQuery != null && xResultDestination(previousQuery) == XSearchEvidence.Destination.RESULTS &&
                    session.active() && xIsForeground() && performGlobalAction(GLOBAL_ACTION_BACK)
            },
            pause = { delay(it) }
        )
    }

    private var xWindowGeneration = 0L
    private var lastXWindowEvent: XSearchConfirmation.Window? = null

    private fun xFillSearch(term: String, session: XSearchSession): AccessibilityNodeInfo? =
        withXSearchNodes(requireComplete = true) { items, nodes ->
            if (XSearchEvidence.hasMarker(nodes) || XSearchEvidence.blockedResult(nodes)) return@withXSearchNodes null
            val index = XSearchEvidence.focusedField(nodes) ?: return@withXSearchNodes null
            val edit = items[index]
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, term)
            }
            if (!edit.refresh() || !edit.isVisibleToUser || !edit.isEnabled || !edit.isEditable ||
                edit.isPassword || !edit.isFocused || edit.packageName?.toString() != "com.twitter.android" ||
                lastXWindowEvent != XSearchConfirmation.Window("com.twitter.android", edit.windowId) ||
                !session.matches(edit) || !edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) null
            else AccessibilityNodeInfo.obtain(edit)
        }

    private suspend fun xFillAndSubmit(query: String, session: XSearchSession, onInput: () -> Unit) =
        XConfirmationWindow().use { snapshots ->
            xResultSession = null
            val confirmation = XSearchConfirmation(query)
            confirmation.fillAndSubmit(
                active = session.active,
                fill = { xFillSearch(query, session) },
                afterInput = { onInput(); delay(500) },
                release = { it.recycle() },
                observe = {
                    snapshots.read(rootInActiveWindow, lastXWindowEvent)?.takeIf { screen ->
                        val field = XSearchEvidence.focusedField(screen.nodes)
                        field != null && session.matches(screen.identities[field])
                    }
                },
                click = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            ).also { if (session.active()) xResultSession = confirmation.accepted }
        }

    private val xVerifiedMemory by lazy { PopularPostMemory(this) }

    private fun xCollectVerified(query: String): PopularPostMemory.VerifiedWrite {
        val collected = onXResults(query) { root, _ -> XAccessibilityCollector.collectVerified(root) }
            ?: return PopularPostMemory.VerifiedWrite()
        if (xResultDestination(query) != XSearchEvidence.Destination.RESULTS) return PopularPostMemory.VerifiedWrite()
        return xVerifiedMemory.saveVerified(collected)
    }

    private fun xCollect(term: String): Int {
        val labels = onXResults(term) { _, items -> items.map { xLabel(it) }.distinct() } ?: return 0
        if (xResultDestination(term) != XSearchEvidence.Destination.RESULTS) return 0
        return xResearchMemory.collect(term, labels)
    }

    private data class XCaptureEvidence(val uri: String, val imageAnchors: List<XImageAssociationGuard.Anchor>)

    private fun xImageFrame(query: String): XImageAssociationGuard.Frame? {
        if (xResultDestination(query) != XSearchEvidence.Destination.RESULTS) return null
        val root = rootInActiveWindow ?: return null
        return try {
            if (!XResultWindow.owns(root, xResultSession?.window?.id ?: return null)) return null
            val bounds = Rect().also(root::getBoundsInScreen)
            val rotation = (getSystemService(WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation ?: return null
            val anchors = XAccessibilityCollector.collectImageAnchors(root) ?: return null
            XImageAssociationGuard.Frame(
                root.windowId, rotation,
                XImageAssociationGuard.Box(bounds.left, bounds.top, bounds.right, bounds.bottom), anchors
            )
        } finally { root.recycle() }
    }

    /** Screenshot evidence is a page capture, not proof of a particular post. */
    private suspend fun captureResearchEvidence(query: String, token: Int): XCaptureEvidence? {
        if (Build.VERSION.SDK_INT < 30) return null
        val beforeFrame = xImageFrame(query)
        return suspendCancellableCoroutine { continuation ->
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val buffer = result.hardwareBuffer
                            try {
                                if (!continuation.isActive || !xResearchActive || token != xResearchToken ||
                                    xResultDestination(query) != XSearchEvidence.Destination.RESULTS) {
                                    if (continuation.isActive) continuation.resume(null)
                                    return
                                }
                                val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                    ?: error("Cannot decode screenshot")
                                val bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false)
                                try {
                                    val values = ContentValues().apply {
                                        put(MediaStore.Downloads.DISPLAY_NAME, "zero_agent_x_" + System.currentTimeMillis() + ".png")
                                        put(MediaStore.Downloads.MIME_TYPE, "image/png")
                                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ZeroAgent")
                                        put(MediaStore.Downloads.IS_PENDING, 1)
                                    }
                                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                        ?: error("Cannot create screenshot")
                                    try {
                                        contentResolver.openOutputStream(uri)?.use { stream ->
                                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                                        } ?: error("Cannot write screenshot")
                                        contentResolver.update(uri, ContentValues().apply {
                                            put(MediaStore.Downloads.IS_PENDING, 0)
                                        }, null, null)
                                        if (continuation.isActive) {
                                            val anchors = XImageAssociationGuard.associate(
                                                beforeFrame, xImageFrame(query), bitmap.width, bitmap.height
                                            )
                                            continuation.resume(XCaptureEvidence(uri.toString(), anchors))
                                        }
                                    } catch (e: Exception) {
                                        contentResolver.delete(uri, null, null)
                                        throw e
                                    }
                                } finally { bitmap.recycle() }
                            } finally { buffer.close() }
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                })
        }
    }

    /** Excludes search fields, navigation and isolated labels from evidence candidates.
     *  Still not a post identity or visual verification.
     */
    private fun xEvidenceLabels(query: String): List<String> {
        val words = query.split(Regex("\\s+")).filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        return onXResults(query) { _, items ->
            items.filter { node ->
                !node.isEditable && !node.isPassword && !node.isFocused &&
                    !node.isClickable
            }.map { xLabel(it) }
                .filter { label ->
                    label.length in 24..1000 &&
                        words.all { label.contains(it, ignoreCase = true) } &&
                        !Regex("(?i)(?:検索結果|検索キーワード|市場調査|search results|search for)").containsMatchIn(label)
                }.distinct().take(30)
        }.orEmpty()
    }

    /** Scroll a visible scrollable descendant rather than the non-scrollable root. */
    private fun scrollXResults(): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            if (root.packageName?.toString() != "com.twitter.android") return false
            fun scroll(node: AccessibilityNodeInfo, depth: Int): Boolean {
                if (depth > 25 || !node.isVisibleToUser) return false
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    try { if (scroll(child, depth + 1)) return true }
                    finally { child.recycle() }
                }
                return node.isScrollable &&
                    node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
            return scroll(root, 0)
        } finally { root.recycle() }
    }

    private fun hasRelevantResult(query: String): Boolean =
        xEvidenceLabels(query).isNotEmpty()

    private fun startXResearch() {
        if (xResearchActive) return
        val log = try { XResearchLog(this) } catch (e: Exception) {
            message?.text = "ログ保存に失敗: " + e.message.orEmpty().take(120)
            return
        }
        activeXLog = log
        log.record("research_button_pressed")
        message?.text = "診断ログ作成: " + log.location()
        val terms = xSearchTerms()
        val term = terms.firstOrNull().orEmpty()
        if (term.length < 2) {
            log.record("invalid_query")
            message?.text = "調査キーワードを2文字以上入力してください。ログ: " + log.location()
            return
        }
        val foreground = rootInActiveWindow
        val isX = foreground?.packageName?.toString() == "com.twitter.android"
        foreground?.recycle()
        if (!isX) {
            log.record("x_not_foreground")
            message?.text = "X公式アプリを前面に開いてください。ログ: " + log.location()
            return
        }
        xResultSession = null
        xResearchActive = true
        minimizeForResearch?.invoke()
        val token = ++xResearchToken
        scope.launch {
            val memory = EpisodeMemory(this@ChromeAssistService)
            try {
                log.record("research_started", "queries=" + terms.size)
                var capturedScreens = 0
                var incomplete = false
                for ((queryIndex, query) in terms.withIndex()) {
                message?.text = "X検索 ${queryIndex + 1}/${terms.size}: $query"
                log?.record("query_started", "index=" + queryIndex + "; length=" + query.length)
                val session = XSearchSession(query) { xResearchActive && token == xResearchToken }
                val prepared = xPrepareSearch(terms.getOrNull(queryIndex - 1), session)
                if (prepared == XSearchNavigation.Outcome.CANCELLED) break
                log.record("search_navigation", "index=$queryIndex; outcome=" + prepared.name)
                if (prepared != XSearchNavigation.Outcome.READY) {
                    incomplete = true
                    log.record("research_stopped", "search_navigation_failed; index=" + queryIndex)
                    message?.text = "X検索欄を自動で開けず停止。ログ: " + log.location()
                    memory.record("x.com", query, "search-tab", "", "", "failed", "検索画面への復帰に失敗")
                    break
                }
                if (!xResearchActive || token != xResearchToken) break
                val submission = xFillAndSubmit(query, session) {
                    memory.record("x.com", query, "search-input", "", "input requested", "unknown", "入力操作を受理。確定直前に表示内容を再確認")
                    message?.text = "検索を自動確定しています"
                }
                if (!session.active()) break
                if (submission == null) {
                    incomplete = true
                    log.record("research_stopped", "search_input_missing")
                    message?.text = "検索欄を手動で開いてから再実行してください"
                    memory.record("x.com", query, "search-input", "", "", "failed", "検索欄が見つからない")
                    break
                }
                log.record("search_submit", "index=$queryIndex; call=" + submission.name)
                if (submission != XSearchConfirmation.Outcome.ACCEPTED) {
                    incomplete = true
                    log.record("research_stopped", "search_input_or_submission_unconfirmed")
                    message?.text = "検索欄の入力または検索操作を確認できませんでした"
                    memory.record("x.com", query, "search-submit", "", "", "unknown",
                        "検索欄の値または確定操作が未確認")
                    break
                }
                val observed = XResultRecovery.observe(
                    nowMs = android.os.SystemClock::elapsedRealtime,
                    isActive = { xResearchActive && token == xResearchToken },
                    pause = { delay(it) },
                    signal = { xSearchObservation(query) }
                )
                when (observed) {
                    XResultRecovery.Outcome.CANCELLED -> break
                    XResultRecovery.Outcome.EMPTY -> {
                        log.record("search_empty_verified", "index=$queryIndex")
                        message?.text = "指定した語の検索結果は0件でした"
                        continue
                    }
                    XResultRecovery.Outcome.BLOCKED,
                    XResultRecovery.Outcome.WRONG_WINDOW,
                    XResultRecovery.Outcome.TIMED_OUT -> {
                        incomplete = true
                        val reason = when (observed) {
                            XResultRecovery.Outcome.BLOCKED -> "認証・制限の表示または観測不足のため停止しました"
                            XResultRecovery.Outcome.WRONG_WINDOW -> "検索確定時のXウィンドウから切り替わったため停止しました"
                            else -> "指定した語の検索結果を確認できず時間切れになりました"
                        }
                        log.record("research_stopped", "results_observation=" + observed.name)
                        message?.text = reason
                        memory.record("x.com", query, "search-results", "", "", "unknown", reason)
                        break
                    }
                    XResultRecovery.Outcome.RESULTS -> Unit
                }
                log.record("search_results_verified", "index=$queryIndex")
                for (page in 1..5) {
                    if (!xResearchActive || token != xResearchToken) break
                    if (xResultDestination(query) != XSearchEvidence.Destination.RESULTS) {
                        incomplete = true
                        log.record("research_stopped", "result_surface_changed; page=$page")
                        break
                    }
                    val before = screenFingerprint().orEmpty()
                    val relevant = hasRelevantResult(query)
                    // A text-only gate misses image posts and cards with split accessibility labels.
                    val capture = withTimeoutOrNull(12000L) { captureResearchEvidence(query, token) }
                    val screenshot = capture?.uri
                    log?.record("screen_capture", "page=" + page + "; text_candidate=" + relevant + "; saved=" + (screenshot != null))
                    if (screenshot != null) capturedScreens++
                    else {
                        incomplete = true
                        log.record("capture_unavailable", "page=" + page + "; screenshot failed or timed out")
                    }
                    if (!xResearchActive || token != xResearchToken ||
                        xResultDestination(query) != XSearchEvidence.Destination.RESULTS) {
                        // Drop only the screenshot created by this interrupted collection.
                        if (screenshot != null) runCatching { contentResolver.delete(android.net.Uri.parse(screenshot), null, null) }
                        incomplete = true
                        log.record("research_stopped", "result_surface_changed_after_capture; page=$page")
                        break
                    }
                    val saved = if (screenshot != null) xCollect(query) else 0
                    if (screenshot != null) {
                        val linkedRegions = capture?.imageAnchors?.takeIf { it.isNotEmpty() }
                            ?.let { anchors -> runCatching {
                                XLocalImageAssociations.record(this@ChromeAssistService, screenshot, anchors)
                            }.getOrDefault(0) } ?: 0
                        log.record("local_image_regions", "page=$page; linked=$linkedRegions")
                        val identified = xCollectVerified(query)
                        log.record("identified_records", "page=$page; added=${identified.added}; updated=${identified.updated}")
                        val candidateLabels = xEvidenceLabels(query)
                        if (!xResearchActive || token != xResearchToken ||
                            xResultDestination(query) != XSearchEvidence.Destination.RESULTS) {
                            incomplete = true
                            break
                        }
                        val recorded = researchEvidenceStore.saveCaptured(query, screenshot, candidateLabels)
                        log?.record("candidates", "page=" + page + "; count=" + recorded)
                        if (LocalSettings(this@ChromeAssistService).get("autoVisionReview") == "true") {
                            val settings = LocalSettings(this@ChromeAssistService)
                            val key = settings.get("apiKey")
                            val model = settings.get("model")
                            val goal = objectiveInput?.text?.toString().orEmpty()
                                .ifBlank { settings.get("objective") }
                            try {
                                if (key.isBlank() || model.isBlank()) {
                                    researchEvidenceStore.saveScreenReview(screenshot, "screen_error",
                                        "OpenRouter model or API key is not configured")
                                } else {
                                    message?.text = "X画像のAI関連性を判定中: $query"
                                    val (verdict, reason) = ResearchVisionReviewer(this@ChromeAssistService)
                                        .reviewVerdict(key, model, goal, query, screenshot)
                                    researchEvidenceStore.saveScreenReview(screenshot, verdict, reason)
                                    log?.record("vision_result", verdict)
                                    // Same explicit opt-in setting governs cloud image extraction.
                                    try {
                                        val likes = withTimeoutOrNull(25000L) {
                                            ResearchVisionReviewer(this@ChromeAssistService)
                                                .extractLikes(key, model, query, screenshot)
                                        }
                                        if (likes == null) {
                                            log?.record("image_likes_timeout", "page=" + page)
                                        } else {
                                            val added = researchEvidenceStore.saveImageLikes(query, screenshot, likes)
                                            log?.record("image_likes_saved", "page=" + page + "; count=" + added)
                                        }
                                    } catch (e: Exception) {
                                        log?.record("image_likes_error", e.javaClass.simpleName)
                                    }
                                    message?.text = "X画像AI判定: $verdict（投稿単位の検証は未完了）"
                                }
                            } catch (e: Exception) {
                                log?.record("vision_error", e.javaClass.simpleName)
                                researchEvidenceStore.saveScreenReview(screenshot, "screen_error",
                                    e.message.orEmpty().take(200))
                                message?.text = "X画像AI判定失敗: " + e.message.orEmpty().take(90)
                            }
                        }
                        memory.record("x.com", query, "screenshot", "", screenshot, "unknown",
                            "Screen captured; $recorded text candidates linked, unverified")
                    }
                    memory.record("x.com", query, "read-results", "", before.take(80),
                        "unknown",
                        if (saved > 0) "いいね数を含む候補を保存" else "候補を抽出できず")
                    message?.text = "X調査 $page/5：関連テキスト ${if (relevant) "あり" else "なし"}、スクショ ${if (screenshot != null) "保存" else "未保存"}、候補 $saved 件"
                    if (page < 5) {
                        if (!xResearchActive || token != xResearchToken ||
                            xResultDestination(query) != XSearchEvidence.Destination.RESULTS) break
                        val scrolled = scrollXResults()
                        log?.record("scroll", "page=" + page + "; success=" + scrolled)
                        if (!scrolled) {
                            incomplete = true
                            log.record("research_stopped", "scroll_unavailable; page=" + page)
                            message?.text = "スクロールできず停止（画面 " + page + "/5）。ログ: " + log.location()
                            break
                        }
                        delay(1600)
                    }
                }
                }
                if (xResearchActive && token == xResearchToken) {
                    message?.text = if (capturedScreens > 0 && !incomplete) {
                         "調査未完了（画面証拠は保存済み・画像内容は未検証）: " + xResearchMemory.summaryAll(terms)
                    } else {
                        "調査未完了: 証拠保存・関連性検証が不足しています。保存済み画面 $capturedScreens 件"
                    }
                }
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { log.record("research_stopped", "exception=" + e.javaClass.simpleName) }
                if (token == xResearchToken) message?.text = "X調査エラー: " + e.message.orEmpty().take(100)
            } finally {
                runCatching { log.record("research_finished", "current=" + (token == xResearchToken)) }
                if (token == xResearchToken) {
                    xResultSession = null
                    xResearchActive = false
                    message?.text = message?.text.toString().take(160) + "\n診断ログ: " + log.location()
                    showXResearchPanel?.invoke()
                }
            }
        }
    }

    private val protectedWords = Regex("login|sign.in|password|checkout|purchase|payment|delete|send|publish|submit|consent|captcha|ログイン|認証|購入|支払|削除|送信|投稿|同意|パスワード", RegexOption.IGNORE_CASE)

    override fun onServiceConnected() {
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = manager
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 12, 20, 12)
            setBackgroundColor(0xB8F2ECFA.toInt())
        }
        val status = TextView(this).apply { text = "ZERO AGENT: ChromeまたはXを開いてください" }
        message = status
        val consent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        consent.addView(TextView(this).apply { text = "Zero AgentはChromeやX上で画面情報を読み取り、操作を補助します。AIへ画面内容が送信される場合があります。使いますか？"; textSize = 16f })
        val choiceRow = LinearLayout(this)
        choiceRow.addView(Button(this).apply {
            text = "使う"
            setOnClickListener {
                browserConsentShown = true
                consent.visibility = android.view.View.GONE
                message?.text = "Zero Agentを使用中。AIの操作提案を利用できます"
            }
        })
        choiceRow.addView(Button(this).apply {
            text = "使わない"
            setOnClickListener {
                browserConsentShown = false
                chromeActive = false
                consent.visibility = android.view.View.GONE
                panel?.visibility = android.view.View.GONE
            }
        })
        consent.addView(choiceRow)
        consentPanel = consent
        val objective = EditText(this).apply {
            hint = "ChromeまたはXで何をしたい？"
            setSingleLine(true)
            setText(LocalSettings(this@ChromeAssistService).get("objective"))
        }
        objectiveInput = objective
        val demoStart = Button(this).apply {
            text = "お手本開始"
            setOnClickListener {
                demonstrating = true
                demoSteps = JSONArray()
                demoGoal = objectiveInput?.text?.toString()?.trim()?.take(150).orEmpty()
                message?.text = "お手本記録中。Chromeを手動操作してください"
            }
        }
        val demoStop = Button(this).apply {
            text = "お手本終了・保存"
            setOnClickListener {
                demonstrating = false
                val prefs = getSharedPreferences("browser_demonstrations", MODE_PRIVATE)
                val old = try { JSONArray(prefs.getString("examples", "[]")) } catch (_: Exception) { JSONArray() }
                val saved = JSONArray()
                for (i in (old.length() - 9).coerceAtLeast(0) until old.length()) saved.put(old.getJSONObject(i))
                if (demoSteps.length() > 0) saved.put(JSONObject().put("goal", demoGoal).put("steps", demoSteps))
                prefs.edit().putString("examples", saved.toString()).apply()
                message?.text = "お手本を保存: " + demoSteps.length() + "操作"
            }
        }
        val suggest = Button(this).apply { text = "AIに操作を提案"; setOnClickListener { analyze() } }
        val accept = Button(this).apply { text = "提案を実行"; isEnabled = false; setOnClickListener { clickApproved() } }
        val auto = Button(this).apply {
            text = "AIで連続操作（最大50回）"
            setOnClickListener {
                if (autoRunning) return@setOnClickListener
                val settings = LocalSettings(this@ChromeAssistService)
                runKey = settings.get("apiKey")
                runModel = settings.get("model")
                runGoal = objectiveInput?.text?.toString()?.take(500).orEmpty().ifBlank { settings.get("objective") }
                if (runKey.isBlank() || runModel.isBlank()) { message?.text = "APIキーとモデルを設定してください"; return@setOnClickListener }
                autoRunning = true
                stepsRemaining = 50
                recentActions.clear()
                recoveryAttempts = 0
                runToken++
                analyze(true, runToken)
            }
        }
        val xResearch = Button(this).apply {
            text = "X公式アプリで検索を許可して調査"
            setOnClickListener { startXResearch() }
        }
        val testLog = Button(this).apply {
            text = "診断ログ保存テスト"
            setOnClickListener {
                try {
                    val log = XResearchLog(this@ChromeAssistService)
                    log.record("manual_save_test")
                    message?.text = "保存成功: " + log.location()
                } catch (e: Exception) {
                    message?.text = "ログ保存失敗: " + e.javaClass.simpleName +
                        ": " + e.message.orEmpty().take(100)
                }
            }
        }
        val xResults = Button(this).apply {
            text = "X調査結果を見る"
            setOnClickListener {
                try {
                    runCatching { activeXLog?.record("results_opened", "activity") }
                    panel?.visibility = android.view.View.GONE
                    startActivity(Intent(this@ChromeAssistService, XResearchResultsActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    message?.text = "X調査結果を別画面で開きました"
                } catch (e: Exception) {
                    panel?.visibility = android.view.View.VISIBLE
                    message?.text = "X調査結果を開けません: " + e.message.orEmpty().take(100)
                    runCatching { activeXLog?.record("results_open_error", e.javaClass.simpleName) }
                }
            }
        }
        val stop = Button(this).apply { text = "停止"; setOnClickListener {
            autoRunning = false; runToken++; stepsRemaining = 0; recentActions.clear()
            xResultSession = null
            xResearchActive = false; xResearchToken++
            runCatching { activeXLog?.record("research_stopped", "stopped_by_user") }
            proposedIndex = null; proposedAction = null; approve?.isEnabled = false
            message?.text = "停止しました。診断ログ: " + (activeXLog?.location() ?: "未作成")
            showXResearchPanel?.invoke()
        } }
        approve = accept
        val dragHandle = TextView(this).apply {
            text = "☰ ここをドラッグして移動"
            textSize = 16f
            setPadding(24, 18, 24, 18)
            setBackgroundColor(0xC8D4C8ED.toInt())
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP; y = (48 * resources.displayMetrics.density).toInt() }
        val controls = listOf(status, objective, demoStart, demoStop, suggest, accept, auto, xResearch, testLog, xResults, stop)
        val closeFloat = Button(this).apply {
            text = "× 閉じる"
            setOnClickListener {
                floatingDismissed = true
                layout.visibility = android.view.View.GONE
            }
        }
        var compact = false
        fun setCompact(value: Boolean) {
            compact = value
            closeFloat.visibility = android.view.View.VISIBLE
            controls.forEach { control ->
                control.visibility = if (value) android.view.View.GONE else android.view.View.VISIBLE
            }
            params.width = if (value) (190 * resources.displayMetrics.density).toInt() else WindowManager.LayoutParams.MATCH_PARENT
            dragHandle.text = if (value) "☰ 移動 / タップで展開" else "☰ ドラッグで縮小・移動"
            if (layout.isAttachedToWindow) manager.updateViewLayout(layout, params)
        }
        minimizeForResearch = { setCompact(true) }
        showXResearchPanel = { setCompact(false) }
        var startRawX = 0f
        var startRawY = 0f
        var startPanelX = 0
        var startPanelY = 0
        var moved = false
        dragHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startPanelX = params.x
                    startPanelY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (!moved && (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12)) {
                        moved = true
                        if (!compact) setCompact(true)
                        startPanelX = params.x
                        startPanelY = params.y
                        startRawX = event.rawX
                        startRawY = event.rawY
                    }
                    if (moved) {
                        val width = if (compact) params.width else resources.displayMetrics.widthPixels
                        val maxX = (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - layout.height).coerceAtLeast(0)
                        params.x = (startPanelX + (event.rawX - startRawX).toInt()).coerceIn(0, maxX)
                        params.y = (startPanelY + (event.rawY - startRawY).toInt()).coerceIn(0, maxY)
                        manager.updateViewLayout(layout, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) setCompact(!compact)
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        val toggle = Button(this).apply {
            text = "小さくする"
            setOnClickListener { setCompact(true) }
        }
        layout.addView(dragHandle); layout.addView(consent); layout.addView(status); layout.addView(objective); layout.addView(demoStart); layout.addView(demoStop); layout.addView(suggest); layout.addView(accept); layout.addView(auto); layout.addView(xResearch); layout.addView(testLog); layout.addView(xResults); layout.addView(stop); layout.addView(toggle); layout.addView(closeFloat)
        manager.addView(layout, params)
        panel = layout
        setCompact(true)
        consent.visibility = android.view.View.GONE
        layout.visibility = android.view.View.GONE
        // CI verifies a real connection, not just the emulator's enabled-service setting.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.util.Log.i("ZeroAgentSmoke", "ChromeAssistService initialized")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val source = XSearchConfirmation.Window(event.packageName?.toString(), event.windowId)
            if (lastXWindowEvent != source) xWindowGeneration++
            lastXWindowEvent = source
            xResultSession?.event(source)
        }
        if (event.packageName?.toString() == packageName) {
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.className?.toString()?.contains("XResearchResultsActivity") == true) {
                panel?.visibility = android.view.View.GONE
            }
            return
        }
        if (event.packageName?.toString() == "com.android.chrome" &&
            event.eventType in setOf(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            val pending = LocalSettings(this).get("seaartPendingState")
            if (pending.isNotBlank()) {
                val settings = LocalSettings(this)
                if (settings.get("seaartChromeEventLogged") != settings.get("seaartPendingSince")) {
                    settings.put("seaartChromeEventLogged", settings.get("seaartPendingSince"))
                    settings.put("seaartActionLog", (settings.get("seaartActionLog") +
                        "Chromeアクセシビリティイベント受信 type=" + event.eventType + "\\n").takeLast(12000))
                }
            }
            if (pending in setOf("awaiting_create", "awaiting_create_navigation", "awaiting_model_menu", "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification", "awaiting_editor_return",
                    "awaiting_lora_menu", "awaiting_lora_choice", "awaiting_editor", "awaiting_prompt_confirmation",
                    "awaiting_generate", "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu", "download_requested")) {
                minimizeForResearch?.invoke()
                if (!floatingDismissed) panel?.visibility = android.view.View.VISIBLE
                consentPanel?.visibility = android.view.View.GONE
            }
            if (pending in setOf("awaiting_create", "awaiting_create_navigation", "awaiting_model_menu",
                    "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_lora_menu", "awaiting_lora_choice",
                    "awaiting_editor", "awaiting_prompt_confirmation", "awaiting_generate",
                    "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu") && !seaartNavigationPolling) {
                seaartNavigationPolling = true
                scope.launch {
                    try {
                        // Keep polling for the lifetime of the current SeaArt run.
                        // A fixed 90-second loop previously expired while the page
                        // was still loading, leaving awaiting_model_menu stranded.
                        while (true) {
                            delay(1500)
                            val prefs = LocalSettings(this@ChromeAssistService)
                            val current = prefs.get("seaartPendingState")
                            if (current !in setOf("awaiting_create", "awaiting_create_navigation",
                                    "awaiting_model_menu", "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification", "awaiting_editor_return", "awaiting_lora_menu",
                                    "awaiting_lora_choice", "awaiting_editor", "awaiting_prompt_confirmation",
                                    "awaiting_generate", "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")) break
                            val since = prefs.get("seaartPendingSince").toLongOrNull() ?: 0L
                            if (since <= 0L || System.currentTimeMillis() - since > 15 * 60_000L) {
                                prefs.put("seaartActionLog", (prefs.get("seaartActionLog") +
                                    "SeaArt poll ended: run timeout at state=" + current + "\\n").takeLast(12000))
                                if (current in setOf("awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu")) {
                                    prefs.put("seaartLastError", "結果または保存を確認できず時間切れです。自動再送は行いません")
                                    prefs.put("seaartPendingState", "generation_result_unknown")
                                } else prefs.put("seaartPendingState", "")
                                break
                            }
                            val activeRoot = rootInActiveWindow
                            val chromeForeground = activeRoot?.packageName?.toString() == "com.android.chrome"
                            // Do not recycle the service-owned active root before advance().
                            if (chromeForeground && !seaartFlowBusy) {
                                seaartFlowBusy = true
                                try {
                                    SeaArtAndroidFlow(this@ChromeAssistService).advance()
                                } catch (error: Exception) {
                                    prefs.put("seaartActionLog", (prefs.get("seaartActionLog") +
                                        "SeaArt advance error state=" + current + " " +
                                        error.javaClass.simpleName + ": " +
                                        (error.message ?: "") + "\\n").takeLast(12000))
                                } finally { seaartFlowBusy = false }
                            }
                        }
                    } finally { seaartNavigationPolling = false }
                }
            }
            if (pending == "download_requested" && !seaartImportPolling) {
                seaartImportPolling = true
                scope.launch {
                    try {
                        repeat(36) {
                            if (LocalSettings(this@ChromeAssistService).get("seaartPendingState") != "download_requested") return@launch
                            val result = SeaArtDownloadImporter.scan(this@ChromeAssistService)
                            if (result.status in setOf("imported", "ambiguous", "copy_outcome_unknown", "permission_needed", "copy_failed")) return@launch
                            delay(5000)
                        }
                        val prefs = LocalSettings(this@ChromeAssistService)
                        if (prefs.get("seaartPendingState") == "download_requested") {
                            prefs.put("seaartLastError", "一致する保存済みファイルを確認できません。ダウンロードは自動でやり直しません")
                            prefs.put("seaartPendingState", "download_result_unknown")
                        }
                    } finally { seaartImportPolling = false }
                }
            }
            if (pending in setOf("awaiting_create", "awaiting_create_navigation", "awaiting_model_menu", "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification", "awaiting_editor_return", "awaiting_lora_menu", "awaiting_lora_choice", "awaiting_editor", "awaiting_prompt_confirmation", "awaiting_generate", "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu") && !seaartFlowBusy) {
                seaartFlowBusy = true
                scope.launch {
                    try {
                        delay(900)
                        SeaArtAndroidFlow(this@ChromeAssistService).advance()
                    } finally { seaartFlowBusy = false }
                }
            }
        }
        if (demonstrating && (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED || event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) recordDemonstration(event)
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val isChrome = isSupportedScreen(event.packageName?.toString())
        if (isChrome) {
            browserTransitionToken++
            val seaartActive = LocalSettings(this).get("seaartPendingState") in setOf(
                "awaiting_create", "awaiting_create_navigation", "awaiting_model_menu", "awaiting_model_choice", "awaiting_model_choice_review", "awaiting_model_recovery", "awaiting_model_verification", "awaiting_editor_return",
                "awaiting_lora_menu", "awaiting_lora_choice", "awaiting_editor", "awaiting_prompt_confirmation",
                "awaiting_generate", "awaiting_download", "awaiting_download_detail", "awaiting_image_download_menu", "download_requested")
            if (seaartActive) minimizeForResearch?.invoke()
            panel?.visibility = android.view.View.VISIBLE
            if (!chromeActive) {
                chromeActive = true
                if (!browserConsentShown && !seaartActive) {
                    consentPanel?.visibility = android.view.View.VISIBLE
                    browserConsentShown = true
                }
            }
        } else if (chromeActive) {
            // Chrome emits short-lived non-browser window events while navigating,
            // opening the keyboard, or changing tabs. Verify the foreground later.
            val token = ++browserTransitionToken
            scope.launch {
                delay(900)
                if (token != browserTransitionToken) return@launch
                val foreground = rootInActiveWindow
                val foregroundPackage = foreground?.packageName?.toString()
                foreground?.recycle()
                if (foregroundPackage == null || foregroundPackage == packageName ||
                    isSupportedScreen(foregroundPackage)) return@launch
                chromeActive = false
                browserConsentShown = false
                panel?.visibility = android.view.View.GONE
                proposedIndex = null
                proposedAction = null
                approve?.isEnabled = false
                autoRunning = false
                runToken++
            }
        }
    }

    private fun analyze(automatic: Boolean = false, token: Int = runToken) {
        if (pending) return
        proposedAction = null
        proposedIndex = null
        approve?.isEnabled = false
        val root = rootInActiveWindow
        if (!isSupportedScreen(root?.packageName?.toString())) {
            message?.text = "ChromeまたはXアプリを開いてから実行してください"
            if (automatic) autoRunning = false
            return
        }
        nodes.forEach { it.recycle() }
        val found = mutableListOf<AccessibilityNodeInfo>()
        val labels = mutableListOf<String>()
        val bounds = mutableListOf<android.graphics.Rect>()
        fun visit(node: AccessibilityNodeInfo, depth: Int): String {
            if (depth > 22 || found.size >= 100 || !node.isVisibleToUser) return ""
            val own = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .joinToString(" ").trim()
            val children = mutableListOf<String>()
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val label = visit(child, depth + 1)
                if (label.isNotBlank() && children.size < 5) children.add(label)
                child.recycle()
            }
            val label = if (own.isNotBlank()) own else children.joinToString(" ").take(120)
            val closeControl = label.trim().matches(Regex("(?i)^(×|✕|✖|✗|x|close|dismiss|閉じる|とじる)$"))
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            if ((node.isClickable || node.isEditable || (own.isNotBlank() && node.childCount == 0)) && !rect.isEmpty && !node.isPassword &&
                label.isNotBlank() && !protectedWords.containsMatchIn(label)) {
                found.add(AccessibilityNodeInfo.obtain(node))
                labels.add(if (closeControl) "閉じる (× / Close)" else label.take(120))
                bounds.add(rect)
            }
            return label
        }
        visit(root, 0)
        root.recycle()
        nodes = found
        nodeLabels = labels
        candidateBounds = bounds
        if (found.isEmpty()) { message?.text = "読み取れる操作対象がありません"; if (automatic) autoRunning = false; return }
        val inventory = JSONArray()
        found.forEachIndexed { i, node ->
            inventory.put(JSONObject().put("id", i).put("editable", node.isEditable).put("clickable", node.isClickable || !node.isEditable).put("text",
                nodeLabels[i]).put("x", candidateBounds[i].centerX()).put("y", candidateBounds[i].centerY()).put("region", if (candidateBounds[i].centerY() > resources.displayMetrics.heightPixels * 0.8) "bottom" else "upper"))
        }
        val settings = LocalSettings(this)
        val key = settings.get("apiKey")
        val model = settings.get("model")
        if (key.isBlank() || model.isBlank()) { message?.text = "アプリでAPIキーとモデルを設定してください"; if (automatic) autoRunning = false; return }
        message?.text = "AIが画面の文字と操作対象を解析しています…"
        pending = true
        scope.launch {
            try {
                val goal = if (automatic) runGoal else objectiveInput?.text?.toString()?.take(500).orEmpty().ifBlank { settings.get("objective") }
                val currentUrl = visibleBrowserUrl()
                val pageContext = "現在URL: ${currentUrl ?: "取得不可（推測禁止）"}\n" +
                    "現在の画面に存在する候補だけを操作すること。すでに目標ページなら遷移ボタンを探さない。ポップアップが操作を妨げている場合は、候補の閉じる/Close/×を優先する。購入・ログイン・同意は実行しない。\n" +
                    "候補一覧: " + inventory.toString() +
                    "\n過去の操作結果（正数は画面変化、負数は変化なし）: " + learnedHints(goal) +
                    "; お手本の操作順: " + demonstrationHints(goal) +
                    "; 過去の実行経験（画面変化は目標達成を意味しない）: " + experienceHints(goal) + "\n直近の試行済み操作（同じ操作を避ける）: " + recentActions.toList().takeLast(8).joinToString("; ")
                // Verify the goal against the freshly observed controls, not against
                // whether a click succeeded or the screen fingerprint changed.
                if (automatic && BrowserAgent.verifyGoal(runKey, runModel, goal,
                        "URL: ${currentUrl ?: "unknown"}; visible controls: ${inventory}")) {
                    if (autoRunning && token == runToken) {
                        autoRunning = false
                        message?.text = "現在の画面から目標達成を確認しました。連続操作を終了します"
                    }
                    return@launch
                }
                if (automatic && (!autoRunning || token != runToken)) return@launch
                val action = BrowserAgent.suggest(if (automatic) runKey else key, if (automatic) runModel else model,
                    "目標: $goal。Chrome画面の候補から安全なクリックまたは入力欄への入力を一つ選んでください。入力が必要な場合は目標に明示された一般的な検索語だけを使ってください。",
                    pageContext)
                if (automatic && (!autoRunning || token != runToken)) return@launch
                val index = Regex("""\[data-za-id="([0-9]+)"\]""")
                    .matchEntire(action.selector)?.groupValues?.get(1)?.toIntOrNull()
                if (action.type == "none") {
                    autoRunning = false
                    message?.text = "AIが次の安全な操作を見つけられませんでした: ${action.explanation.take(140)}。目標達成は未確認です"
                    return@launch
                }
                if (action.type in listOf("click", "fill") && index != null && index in nodes.indices && (if (action.type == "fill") nodes[index].isEditable && action.value.length <= 300 else nodes[index].isClickable) && nodes[index].refresh() && nodes[index].isVisibleToUser) {
                    proposedAction = action
                    proposedIndex = index
                    message?.text = "AI提案: ${action.explanation}\n操作: ${action.type} / 対象: ${nodeLabels.getOrNull(index)}\n入力: ${if (action.type == "fill") action.value else "なし"}"
                    approve?.isEnabled = !automatic
                    if (automatic) {
                        val actionSignature = "${currentUrl.orEmpty()}|${action.type}|${nodeLabels[index]}|${action.value}"
                        if (!recentActions.add(actionSignature)) {
                            autoRunning = false
                            message?.text = "同じ操作の繰り返しを検出したため停止しました。画面と目標を確認してください"
                            return@launch
                        }
                        delay(650)
                        if (autoRunning && token == runToken) {
                            val learningLabel = nodeLabels.getOrNull(index).orEmpty()
                            val before = screenFingerprint()
                            val succeeded = clickApproved(true)
                            val changed = succeeded && screenChanged(before)
                            if (action.type == "click") learnClick(goal, learningLabel, changed && succeeded)
                            rememberOutcome(goal, learningLabel, action.type, when { !succeeded -> "failed"; changed -> "screen_changed"; else -> "no_change" })
                            stepsRemaining--
                            val canContinue = stepsRemaining > 0 &&
                                autoRunning && token == runToken &&
                                (changed || recoveryAttempts < maxRecoveryAttempts)
                            if (canContinue) {
                                if (!changed) {
                                    // One bounded recovery: re-observe and ask for a DIFFERENT
                                    // visible action. The existing recentActions guard prevents
                                    // repeating the same URL/label/action/value combination.
                                    recoveryAttempts++
                                    message?.text = "操作結果を再確認します（復旧 $recoveryAttempts / $maxRecoveryAttempts）"
                                } else {
                                    recoveryAttempts = 0
                                    message?.text = "画面の変化を確認。次の操作を解析します"
                                }
                                pending = false
                                analyze(true, token)
                            } else {
                                autoRunning = false
                                message?.text = when {
                                    !succeeded -> "操作に失敗したため停止しました"
                                    !changed -> "画面変化なし。復旧回数の上限に達したため停止しました。目標達成は未確認です"
                                    stepsRemaining <= 0 -> "最大50回の操作を終了しました。目標達成は未確認です"
                                    else -> "連続操作を停止しました。目標達成は未確認です"
                                }
                            }
                        }
                    }
                } else { message?.text = "安全に操作できる候補はありません"; if (automatic) autoRunning = false }
            } catch (e: Exception) { if (!automatic || token == runToken) message?.text = "解析エラー: ${e.message?.take(120)}"; if (automatic) autoRunning = false }
            finally { pending = false }
        }
    }

    private fun scrollChrome(forward: Boolean = true) {
        proposedIndex = null
        approve?.isEnabled = false
        val root = rootInActiveWindow
        if (!isSupportedScreen(root?.packageName?.toString())) {
            message?.text = "ChromeまたはXアプリを開いてください"
            return
        }
        fun scroll(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 18) return false
            if (node.isVisibleToUser && node.isScrollable &&
                node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val done = scroll(child, depth + 1)
                child.recycle()
                if (done) return true
            }
            return false
        }
        message?.text = if (scroll(root, 0)) "スクロールしました。再解析してください" else "スクロール対象がありません"
        root.recycle()
    }

    private fun recordDemonstration(event: AccessibilityEvent) {
        if (!isSupportedScreen(event.packageName?.toString()) || demoSteps.length() >= 80) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - demoLastEventAt < 300) return
        val source = event.source ?: return
        if (source.isPassword || !source.isVisibleToUser) { source.recycle(); return }
        val label = source.contentDescription?.toString().orEmpty().ifBlank { source.text?.toString().orEmpty() }.take(70)
        val safeLabel = if (source.isEditable || protectedWords.containsMatchIn(label)) "" else label
        val rect = android.graphics.Rect()
        source.getBoundsInScreen(rect)
        source.recycle()
        demoLastEventAt = now
        val kind = if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) "scroll" else "click"
        demoSteps.put(JSONObject().put("action", kind).put("label", safeLabel)
            .put("xPercent", rect.centerX() * 100 / resources.displayMetrics.widthPixels.coerceAtLeast(1))
            .put("yPercent", rect.centerY() * 100 / resources.displayMetrics.heightPixels.coerceAtLeast(1))
            .put("region", if (rect.centerY() > resources.displayMetrics.heightPixels * 0.8) "bottom" else "upper"))
        message?.text = "お手本記録中: " + demoSteps.length() + "操作"
    }

    private fun demonstrationHints(goal: String): String {
        if (goal.isBlank()) return ""
        val prefs = getSharedPreferences("browser_demonstrations", MODE_PRIVATE)
        val examples = try { JSONArray(prefs.getString("examples", "[]")) } catch (_: Exception) { JSONArray() }
        val matched = mutableListOf<String>()
        for (i in 0 until examples.length()) {
            val example = examples.optJSONObject(i) ?: continue
            val name = example.optString("goal")
            if (name.isNotBlank() && (goal.contains(name, true) || name.contains(goal, true)))
                matched.add(example.optJSONArray("steps")?.toString()?.take(1800).orEmpty())
        }
        return matched.takeLast(2).joinToString("; ").take(3500)
    }

    private fun learnClick(goal: String, label: String, changed: Boolean) {
        if (goal.isBlank() || label.isBlank() || protectedWords.containsMatchIn(label)) return
        val prefs = getSharedPreferences("browser_click_learning", MODE_PRIVATE)
        val key = (goal.trim().lowercase() + "|" + label.trim().lowercase()).take(180)
        val old = prefs.getInt(key, 0)
        prefs.edit().putInt(key, (old + if (changed) 1 else -1).coerceIn(-5, 10)).apply()
    }

    // Bounded device-local experience memory. Never persist entered values or full URLs.
    private fun rememberOutcome(goal: String, label: String, type: String, outcome: String) {
        if (goal.isBlank() || label.isBlank() || type !in listOf("click", "fill") ||
            protectedWords.containsMatchIn(label)) return
        val prefs = getSharedPreferences("agent_experience_v1", MODE_PRIVATE)
        val old = try { JSONArray(prefs.getString("history", "[]")) } catch (_: Exception) { JSONArray() }
        val history = JSONArray()
        for (i in (old.length() - 79).coerceAtLeast(0) until old.length()) {
            old.optJSONObject(i)?.let { history.put(it) }
        }
        val host = try {
            val raw = visibleBrowserUrl().orEmpty()
            val normalized = if (raw.contains("://")) raw else "https://$raw"
            Uri.parse(normalized).host.orEmpty().take(120)
        } catch (_: Exception) { "" }
        history.put(JSONObject()
            .put("goal", goal.trim().lowercase().take(120))
            .put("host", host)
            .put("label", label.take(80))
            .put("action", type)
            .put("outcome", outcome)
            .put("at", System.currentTimeMillis()))
        prefs.edit().putString("history", history.toString()).apply()
    }

    private fun experienceHints(goal: String): String {
        if (goal.isBlank()) return ""
        val raw = getSharedPreferences("agent_experience_v1", MODE_PRIVATE)
            .getString("history", "[]")
        val history = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val normalized = goal.trim().lowercase().take(120)
        val hints = mutableListOf<String>()
        for (i in (history.length() - 1) downTo 0) {
            val item = history.optJSONObject(i) ?: continue
            if (item.optString("goal") != normalized) continue
            hints.add("${item.optString("host")}: ${item.optString("action")} ${item.optString("label")} => ${item.optString("outcome")}")
            if (hints.size == 8) break
        }
        return hints.joinToString("; ").take(1300)
    }

    private fun learnedHints(goal: String): String {
        if (goal.isBlank()) return ""
        val prefix = goal.trim().lowercase() + "|"
        return getSharedPreferences("browser_click_learning", MODE_PRIVATE).all.entries
            .filter { it.key.startsWith(prefix) && it.value is Int }
            .sortedByDescending { it.value as Int }
            .take(12)
            .joinToString("; ") { it.key.removePrefix(prefix).take(70) + "=" + it.value }
            .take(1000)
    }

    private fun visibleBrowserUrl(): String? {
        val root = rootInActiveWindow ?: return null
        if (!isSupportedScreen(root.packageName?.toString())) { root.recycle(); return null }
        var url: String? = null
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 16 || url != null) return
            if (node.isVisibleToUser && !node.isPassword) {
                val value = node.text?.toString()?.trim().orEmpty()
                val id = node.viewIdResourceName.orEmpty()
                if ((id.contains("url_bar") || id.contains("location_bar")) &&
                    (value.startsWith("https://") || value.startsWith("http://") ||
                     Regex("^[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(/.*)?$").matches(value))) {
                    url = value.take(500)
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
                child.recycle()
            }
        }
        walk(root, 0)
        root.recycle()
        return url
    }

    private fun screenFingerprint(): String? {
        val root = rootInActiveWindow ?: return null
        if (!isSupportedScreen(root.packageName?.toString())) { root.recycle(); return null }
        val parts = mutableListOf<String>()
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 18 || parts.size >= 120) return
            if (node.isVisibleToUser && !node.isPassword) {
                val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).joinToString(" ").trim()
                if (label.isNotEmpty()) parts.add(label.take(100))
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                visit(child, depth + 1)
                child.recycle()
            }
        }
        visit(root, 0)
        root.recycle()
        return ("url=" + (visibleBrowserUrl() ?: "unknown") + "|" + parts.joinToString("|")).take(8000)
    }

    private suspend fun screenChanged(before: String?): Boolean {
        if (before == null) return false
        repeat(8) {
            delay(450)
            val after = screenFingerprint()
            if (after != null && after != before) return true
        }
        return false
    }

    private fun clickNodeOrTap(node: AccessibilityNodeInfo, index: Int): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val rect = candidateBounds.getOrNull(index) ?: return false
        if (rect.isEmpty) return false
        panel?.visibility = android.view.View.GONE
        val path = Path().apply { moveTo(rect.centerX().toFloat(), rect.centerY().toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                panel?.visibility = android.view.View.VISIBLE
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                panel?.visibility = android.view.View.VISIBLE
                message?.text = "座標タップがキャンセルされました"
            }
        }, null)
    }

    private fun clickApproved(automatic: Boolean = false): Boolean {
        val index = proposedIndex ?: return false
        val action = proposedAction ?: return false
        proposedIndex = null
        proposedAction = null
        approve?.isEnabled = false
        val node = nodes.getOrNull(index) ?: return false
        val before = if (!automatic) screenFingerprint() else null
        val learningLabel = nodeLabels.getOrNull(index).orEmpty()
        val learningGoal = objectiveInput?.text?.toString().orEmpty().ifBlank { LocalSettings(this).get("objective") }
        val root = rootInActiveWindow
        val name = listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).joinToString(" ")
        if (isSupportedScreen(root?.packageName?.toString()) && node.refresh() &&
            node.isVisibleToUser && (if (action.type == "fill") node.isEditable else !candidateBounds[index].isEmpty) && !node.isPassword &&
            !protectedWords.containsMatchIn(name)) {
            val success = if (action.type == "fill" && action.value.length <= 300) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.value) }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } else if (action.type == "click") clickNodeOrTap(node, index) else false
            message?.text = if (success) "操作しました。${if (automatic) "次の画面を確認中" else "次の操作は再提案してください"}" else "操作できませんでした"
            root?.recycle()
            if (success && !automatic) scope.launch {
                val changed = screenChanged(before)
                if (action.type == "click") learnClick(learningGoal, learningLabel, changed)
                rememberOutcome(learningGoal, learningLabel, action.type, if (changed) "screen_changed" else "no_change")
                message?.text = if (changed) "画面変化を確認し、操作結果を学習しました" else "画面変化を確認できず、失敗候補として記録しました"
            }
            return success
        } else message?.text = "画面が変わりました。再解析してください"
        root?.recycle()
        return false
    }

    override fun onInterrupt() {}
    override fun onDestroy() {
        autoRunning = false
        runToken++
        panel?.let { wm?.removeView(it) }
        nodes.forEach { it.recycle() }
        scope.cancel()
        super.onDestroy()
    }
}