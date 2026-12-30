package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import androidx.annotation.RequiresApi
import android.text.InputType
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.handfree.app.agent.ActionApproval
import com.handfree.app.agent.ActionPolicy
import com.handfree.app.agent.ActionResult
import com.handfree.app.agent.ActionRisk
import com.handfree.app.agent.Bounds
import com.handfree.app.agent.BrowserProfile
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.DeviceController
import com.handfree.app.agent.ScreenImage
import com.handfree.app.agent.ScreenNode
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.agent.Slider
import com.handfree.app.agent.TargetGrid
import com.handfree.app.agent.remap
import com.handfree.app.data.SettingsStore
import com.handfree.app.session.SessionStore
import com.handfree.app.session.SessionPhase
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

@Suppress("DEPRECATION")
class HandFreeAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var overlay: FloatingAssistant
    private val numbers by lazy { NumberOverlay(this) }
    private var apps: Map<String, String> = emptyMap()
    private var appList = ""
    private val screenChanges = Channel<Unit>(Channel.CONFLATED)
    private var overlayJob: Job? = null
    private var learnJob: Job? = null
    private var initialObservation: Job? = null

    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = DocumentInput(this)

    override fun onServiceConnected() {
        // A reconnect after process death or a Settings re-toggle gets a new
        // instance, and the same instance can be reconnected too; never stack
        // a second overlay or collector on top of the old one.
        current?.takeIf { it !== this }?.let { old ->
            if (old::overlay.isInitialized) old.overlay.close()
            old.numbers.clear()
        }
        if (::overlay.isInitialized) overlay.close()
        overlayJob?.cancel()
        current = this
        connection.value = true
        overlay = FloatingAssistant(this)
        overlayJob = scope.launch {
            // A failing overlay is cosmetic; it must never take down the
            // accessibility service the voice session depends on.
            SessionStore.state.collect { state ->
                if (!state.canUseScreen || state.approvalId != null) numbers.clear()
                runCatching { overlay.render(state) }
                if (state.phase == SessionPhase.Teaching && initialObservation == null) {
                    initialObservation = scope.launch {
                        while (SessionStore.state.value.phase == SessionPhase.Teaching && current === this@HandFreeAccessibilityService) {
                            recordDemonstrationScreen()
                            delay(450)
                        }
                    }
                } else if (state.phase != SessionPhase.Teaching) {
                    initialObservation?.cancel()
                    initialObservation = null
                    learnJob?.cancel()
                }
            }
        }
    }

    private fun recordDemonstrationScreen() {
        if (SessionStore.state.value.phase != SessionPhase.Teaching || current !== this) return
        runCatching { Demonstration.observe(this, capture()) }
    }

    // Only the explicit offline demonstration inspects a click source.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (SessionStore.state.value.canUseScreen && event != null && event.packageName?.toString() != packageName) {
                screenChanges.trySend(Unit)
                if (SessionStore.state.value.phase == SessionPhase.Teaching) {
                    if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                        val source = event.source
                        try { Demonstration.click(event, source) } finally { source?.recycle() }
                    }
                    learnJob?.cancel()
                    learnJob = scope.launch {
                        delay(120)
                        recordDemonstrationScreen()
                    }
                }
                if (numbers.affectedBy(event.eventTime) && (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) {
                    // IME and overlay window notifications need not change the target. Recheck the
                    // full foreground observation; an actual scroll in that window always expires it.
                    val now = runCatching { capture() }.getOrNull()
                    if (now == null || (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && event.windowId == now.windowId)) {
                        numbers.clear()
                    } else numbers.hideIfChanged(now)
                }
            }
        } catch (_: Exception) {
            // An event callback must never crash the service. The agent
            // re-observes the screen on its own timeout when no event arrives.
        }
    }

    override fun onInterrupt() {
        // Interrupt means the system wants this service to pause its feedback.
        // Ending the user's voice session here was the reason a session died
        // silently when Android touched the service. Nothing is disconnected:
        // keep the state accurate and let the session decide what to do.
        SessionStore.event("notice", "Accessibility সার্ভিস একটি বাধার সম্মুখীন হয়েছে।")
    }

    override fun onDestroy() {
        if (current === this) {
            Demonstration.stop()
            current = null
            connection.value = false
        }
        // Do not kill a running voice session here: Android destroys accessibility
        // services on package update or memory pressure, and the session can
        // survive and reconnect. The session itself checks the connection before
        // each device action and reports when it is truly unavailable.
        overlayJob?.cancel()
        overlayJob = null
        numbers.clear()
        if (::overlay.isInitialized) overlay.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) Demonstration.stop()
        numbers.clear()
        // Called before onDestroy when Android disables the service. Reflecting it
        // immediately keeps the app from offering a session it cannot control.
        if (current === this) {
            current = null
            connection.value = false
        }
        return super.onUnbind(intent)
    }

    private fun refreshApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(intent, 0)
            .distinctBy { it.activityInfo.packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
        appList = apps.entries.sortedBy { it.value.lowercase() }.take(100)
            .joinToString("\n") { "${it.value.take(60)}=${it.key}" }
    }

    fun resolveLaunchableApp(label: String): String? {
        if (!SessionStore.state.value.canUseScreen) return null
        fun find(): String? = apps.entries.filter { it.value.trim().equals(label, ignoreCase = true) }
            .singleOrNull()?.key
        return find() ?: run {
            refreshApps()
            find()
        }
    }

    /**
     * Some phones keep the service bound while its accessibility feedback is
     * switched off, which is the "on but not working" state. AccessibilityManager
     * reflects the system's real flag.
     */
    fun feedbackAvailable(): Boolean = getSystemService(AccessibilityManager::class.java).isEnabled

    private fun foregroundScreen(): ScreenSnapshot {
        val root = rootInActiveWindow ?: return ScreenSnapshot("unavailable", emptyList(), appList)
        return try {
            ScreenSnapshot(root.packageName?.toString().orEmpty(), emptyList(), appList, windowId = root.windowId)
        } finally { root.recycle() }
    }

    private fun displayUnavailable() = getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
        !getSystemService(PowerManager::class.java).isInteractive

    private fun protectedPackage(name: String) = ActionPolicy.isSystemConsent(name) || ActionPolicy.isCredentialApp(name)

    fun capture(): ScreenSnapshot {
        // Never throw from a device read: the agent treats a failed observation
        // as a step failure and retries, but an exception here would surface as
        // a generic session error.
        if (!SessionStore.state.value.canUseScreen) {
            return ScreenSnapshot("unavailable", emptyList(), note = "No active screen session.")
        }
        if (displayUnavailable()) {
            return ScreenSnapshot("locked", emptyList(), note = "Device is locked. Ask the user to unlock it manually.")
        }
        val teaching = SessionStore.state.value.phase == SessionPhase.Teaching
        if (!teaching && apps.isEmpty()) refreshApps()
        val root = rootInActiveWindow
            ?: return ScreenSnapshot("unavailable", emptyList(), appList, "No readable window. Try wait, home or launch_app; do not invent targets.")
        try {
            val foreground = root.packageName?.toString().orEmpty()
            if (foreground == packageName) return ScreenSnapshot(foreground, emptyList(), appList,
                "Hand Free is in the foreground. Its content is private. Use launch_app or home to begin.", windowId = root.windowId)
            if (protectedPackage(foreground)) return ScreenSnapshot(foreground, emptyList(), appList,
                "Android consent, installation and credential screens are private. Ask the user to handle this screen.",
                windowId = root.windowId, protectedWindow = true)
            val browser = BrowserProfile.find(foreground, apps[foreground].orEmpty())
            val collected = mutableListOf<ScreenNode>()
            var visited = 0
            var complete = true
            fun walk(node: AccessibilityNodeInfo, path: List<Int>) {
                if (!node.isVisibleToUser || node.packageName?.toString() != foreground) return
                if (path.size > 40) {
                    complete = false
                    return
                }
                val entry = node.snapshot(path)
                if (entry.label.isNotBlank() || entry.clickable || entry.longClickable || entry.editable || entry.scrollable ||
                    entry.slider != null || entry.role.endsWith("WebView")) collected += entry
                if (entry.password) return
                for (index in 0 until node.childCount) {
                    if (++visited > MAX_TREE_VISITS) {
                        complete = false
                        break
                    }
                    val child = node.getChild(index) ?: continue
                    try { walk(child, path + index) } finally { child.recycle() }
                }
            }
            walk(root, emptyList())
            // Prioritize across the scanned tree, including controls after long web text sections.
            val labelled = collected.map { node ->
                if (!node.clickable || node.label.isNotBlank() || node.password || node.editable) node
                else node.copy(label = collected.firstOrNull { child ->
                    !child.password && !child.editable && child.label.isNotBlank() && child.path.size > node.path.size &&
                        child.path.take(node.path.size) == node.path
                }?.label.orEmpty(), inherited = true)
            }
            val kept = if (browser.interactiveFirst) labelled.sortedBy { node ->
                when {
                    BrowserProfile.isAddressBar(foreground, node) || node.focused -> 0
                    node.editable || node.scrollable || node.role.endsWith("WebView") -> 1
                    node.clickable || node.longClickable || node.role.contains("Link", ignoreCase = true) -> 2
                    else -> 3
                }
            } else labelled.sortedByDescending { it.focused && it.editable && !it.password }
            val ordered = kept.mapIndexed { index, node -> node.copy(id = index + 1) }
            val nodes = ordered.take(browser.maxNodes)
            val (width, height) = displaySize()
            val note = buildString {
                if (foreground == ActionPolicy.GOOGLE_DOCS) appendLine("Google Docs: use Edit mode, focus the body, then get_screen and insert_text. Never replace the body using type_text.")
                if (browser.isBrowser) appendLine("Browser: interactive elements are listed first. Enter submits a focused address bar. Web targets can change while the page loads.")
                if (collected.size > browser.maxNodes || !complete) append("Screen truncated. Scroll to reveal other content.")
            }.trim()
            val editor = if (Build.VERSION.SDK_INT >= 33 && foreground == ActionPolicy.GOOGLE_DOCS && !teaching && complete && ordered.none { it.password })
                (inputMethod as? DocumentInput)?.stamp(foreground) else null
            return ScreenSnapshot(foreground, nodes, if (teaching) "" else appList, note, width, height, windowId = root.windowId,
                localNodes = ordered, treeComplete = complete, docsEditor = editor).also(numbers::hideIfChanged)
        } finally { root.recycle() }
    }

    private fun AccessibilityNodeInfo.snapshot(path: List<Int>, id: Int = 0): ScreenNode {
        val hidden = isCredentialField()
        val label = if (hidden) "[password hidden]" else listOfNotNull(
            text?.toString(), contentDescription?.toString(), hintText?.toString(),
        ).distinct().joinToString(" / ")
        val rect = Rect().also(::getBoundsInScreen)
        val actions = actionList
        return ScreenNode(
            id, label, if (hidden) "" else viewIdResourceName.orEmpty(), className?.toString().orEmpty(),
            Bounds(rect.left, rect.top, rect.right, rect.bottom),
            clickable = isClickable || actions.any { it.id == AccessibilityNodeInfo.ACTION_CLICK },
            editable = isEditable, scrollable = isScrollable, enabled = isEnabled,
            password = hidden, checked = isChecked, path = path, focused = isFocused,
            multiline = !hidden && isEditable && (isMultiLine || inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0),
            selectionStart = if (!hidden && isEditable && isFocused) textSelectionStart else -1,
            selectionEnd = if (!hidden && isEditable && isFocused) textSelectionEnd else -1,
            longClickable = isLongClickable || actions.any { it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK },
            slider = if (!hidden && actions.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id })
                rangeInfo?.takeIf { it.min.isFinite() && it.max.isFinite() && it.max > it.min && it.current in it.min..it.max }
                    ?.let { Slider(it.min, it.max, it.current, it.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT) } else null,
            actionLabel = if (hidden) "" else actions.filter {
                it.id == AccessibilityNodeInfo.ACTION_CLICK || it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK
            }.mapNotNull { it.label?.toString() }.joinToString(" / ").take(180),
        )
    }

    suspend fun act(action: DeviceAction, observed: ScreenSnapshot? = null, approval: ActionApproval? = null): ActionResult {
        currentCoroutineContext().ensureActive()
        if (SessionStore.state.value.phase == SessionPhase.Teaching) return ActionResult(false, "Demonstration is read-only.")
        if (!SessionStore.state.value.canUseScreen) return ActionResult(false, "Screen controls inactive.")
        numbers.clear()
        action.validationError()?.let { return ActionResult(false, it) }
        if (displayUnavailable()) return ActionResult(false, "Device is locked or the display is off.")
        if (!action.usesScreen) {
            // Preserve the local navigation fast path; only an approval needs a full screen comparison.
            if (!isAccessibilityEnabled()) return ActionResult(false,
                "Accessibility is not working. Ask the user to turn Hand Free off and on in Android Settings → Accessibility.")
            val fresh = if (approval != null || action.sensitive) capture() else foregroundScreen()
            authorizationFailure(action, action, fresh, approval)?.let { return it }
            return when {
                action.isNavigation -> performGlobal(action)
                action.kind == "launch_app" -> performLaunch(action)
                action.kind == "open_url" -> performOpenUrl(action)
                else -> {
                    delay(action.waitMillis?.toLong() ?: 1200L)
                    ActionResult(true, "Waited for the screen to settle.")
                }
            }
        }
        if (observed == null) return ActionResult(false, "Observe the screen before acting.")
        val fresh = capture()
        if (!fresh.sameWindowAs(observed)) {
            return ActionResult(false, "The foreground window changed. Re-observe and choose a new action; no action was performed.")
        }
        if (fresh.protectedWindow || fresh.packageName in setOf(packageName, "unavailable", "locked", "")) {
            return ActionResult(false, "No readable app is available for this action.")
        }
        val old = action.nodeId?.let { id ->
            observed.nodes.firstOrNull { it.id == id } ?: return ActionResult(false, "Use a node ID from the latest observation.")
        }
        val target = old?.let { fresh.remap(it) ?: return ActionResult(false, "The target changed. Re-observe and choose a new action.") }
        val remappedAction = action.copy(nodeId = target?.id)
        if (target?.password == true || target?.enabled == false) return ActionResult(false, "Target is protected or disabled.")
        if (action.kind == "insert_text") {
            if (!observed.sameCompleteScreenAs(fresh)) return ActionResult(false, "Editor changed. Call get_screen and review again.")
            authorizationFailure(action, remappedAction, fresh, approval)?.let { return it }
            clearPendingScreenEvents()
            return insertDocumentText(fresh, target, checkNotNull(action.text))
        }
        val point = action.kind == "tap_point"
        if ((point || action.kind in setOf("swipe", "drag", "zoom_in", "zoom_out")) && !observed.sameCompleteScreenAs(fresh)) {
            return ActionResult(false, "The screen changed or could not be fully verified for coordinates. Re-observe or use a node action.")
        }

        if (action.kind == "zoom_in" || action.kind == "zoom_out") {
            val area = contentArea(fresh)
            val b = target!!.bounds
            if (!area.intersect(b.left, b.top, b.right, b.bottom) || minOf(area.width(), area.height()) < resources.displayMetrics.density * 96)
                return ActionResult(false, "Choose a larger visible target.")
            authorizationFailure(action, remappedAction, fresh, approval)?.let { return it }
            clearPendingScreenEvents()
            val cx = area.exactCenterX()
            val cy = area.exactCenterY()
            val start = if (action.kind == "zoom_in") .12f else .39f
            return result(gesture(cx + area.width() * start, cy, cx + area.width() * (.51f - start), cy, 400, cx))
        }
        if (point || action.kind in setOf("swipe", "drag")) {
            val area = contentArea(fresh)
            val x1 = (if (point) action.x!! else action.startX!!) * fresh.width
            val y1 = (if (point) action.y!! else action.startY!!) * fresh.height
            val x2 = if (point) x1 else action.endX!! * fresh.width
            val y2 = if (point) y1 else action.endY!! * fresh.height
            if (!area.contains(x1.toInt(), y1.toInt()) || !area.contains(x2.toInt(), y2.toInt())) {
                return ActionResult(false, "Keep gestures inside the app content, clear of the keyboard and system bars.")
            }
            if (point && !isSafeTapPoint(fresh, x1, y1)) return ActionResult(false, "That point could not be verified as safe.")
            authorizationFailure(action, remappedAction, fresh, approval)?.let { return it }
            clearPendingScreenEvents()
            return result(gesture(x1, y1, x2, y2, if (point) 70 else 400))
        }
        if (action.kind == "scroll") {
            authorizationFailure(action, remappedAction, fresh, approval)?.let { return it }
            clearPendingScreenEvents()
            return scrollWithFallback(fresh, target, action.direction!!, approval != null, action.scrollAmount)
        }
        val selected = checkNotNull(target)
        val effective = if (action.kind in setOf("tap", "long_press")) {
            val before = ActionPolicy.clickTarget(action, observed, checkNotNull(old))
            val after = ActionPolicy.clickTarget(remappedAction, fresh, selected)
            if (!before.sameTargetAs(after)) return ActionResult(false, "The clickable target changed. Re-observe before acting.")
            after
        } else selected
        val node = resolve(fresh, effective.path) ?: return ActionResult(false, "Target disappeared. Re-observe.")
        try {
            if (!node.isVisibleToUser || !node.isEnabled || node.isCredentialField() ||
                !node.snapshot(effective.path, effective.id).sameTargetAs(effective.nativeNode())) {
                return ActionResult(false, "The target changed or is protected. Re-observe.")
            }
            authorizationFailure(action, remappedAction, fresh, approval)?.let { return it }
            clearPendingScreenEvents()
            return when (action.kind) {
                "tap", "long_press" -> {
                    val semantic = if (action.kind == "tap") AccessibilityNodeInfo.ACTION_CLICK else AccessibilityNodeInfo.ACTION_LONG_CLICK
                    if (node.performAction(semantic)) result(true)
                    else ActionResult(false, "Android did not expose a working click for this element. Re-observe or use a confirmed visual tap.")
                }
                "type_text" -> setText(node, action.text!!, fresh, selected)
                "press_enter" -> pressEnter(node, fresh, selected)
                "set_progress" -> {
                    val range = checkNotNull(selected.slider)
                    val goal = range.target(action.percent!!)
                    val ok = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, Bundle().apply {
                        putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, goal)
                    })
                    if (!ok) result(false) else {
                        // Android may accept the write before updating the cached node. Only repeat the read.
                        var value: Float? = null
                        var verified = false
                        for (attempt in 1..10) {
                            delay(80)
                            if (!SessionStore.state.value.canUseScreen || displayUnavailable() || !node.refresh()) break
                            if (Build.VERSION.SDK_INT >= 33) clearCache()
                            val now = capture()
                            if (!now.sameWindowAs(fresh) || now.protectedWindow || !now.treeComplete) break
                            val reading = now.nodes.singleOrNull {
                                it.path == selected.path && it.viewId == selected.viewId && it.role == selected.role && it.bounds == selected.bounds &&
                                    !it.password && it.enabled && it.slider?.min == range.min && it.slider.max == range.max
                            }?.slider ?: break
                            value = reading.current
                            if (kotlin.math.abs(reading.current - goal) < .001f && node.rangeInfo?.current == reading.current) {
                                verified = true
                                break
                            }
                        }
                        ActionResult(verified, "Slider requested=$goal, observed=$value, verified=$verified. Do not retry without review.")
                    }
                }
                else -> ActionResult(false, "Unsupported action.")
            }
        } finally { node.recycle() }
    }

    private fun authorizationFailure(
        requested: DeviceAction,
        remapped: DeviceAction,
        fresh: ScreenSnapshot,
        approval: ActionApproval?,
    ): ActionResult? {
        val policy = ActionPolicy.assess(remapped, fresh)
        if (policy.risk == ActionRisk.UserOnly) return ActionResult(false, policy.reason)
        if ((approval != null || policy.risk == ActionRisk.Confirm) && approval?.consume(requested, fresh) != true) {
            return ActionResult(false, "The approval is missing, expired, or the screen changed. Ask for a new one after observing.")
        }
        return null
    }

    private suspend fun insertDocumentText(screen: ScreenSnapshot, target: ScreenNode?, text: String): ActionResult {
        val session = SessionStore.state.value
        fun current() = SessionStore.state.value.let { it.canUseScreen && it.sessionId == session.sessionId &&
            it.taskId == session.taskId && it.phase != SessionPhase.Teaching && HandFreeAccessibilityService.current === this && !displayUnavailable() &&
            foregroundScreen().let { now -> now.windowId == screen.windowId && now.packageName == screen.packageName } }
        val unavailable = ActionResult(false, "No safe document cursor. Enter Edit mode and place the cursor. For an authorized Google document use Workspace append_doc on a new instruction.")
        if (!current()) return unavailable
        if (Build.VERSION.SDK_INT >= 33) {
            val input = inputMethod as? DocumentInput
            if (input != null && input.stamp(screen.packageName) != null) {
                if (!screen.sameCompleteScreenAs(capture())) return unavailable
                return input.insert(screen, target, text, ::current)
            }
        }
        // Legacy editors must expose their entire plain text. Do not reconstruct rich or truncated documents.
        if (target == null || target.role != "android.widget.EditText" || !target.multiline || !target.focused) return unavailable
        val node = resolve(screen, target.path) ?: return unavailable
        try {
            if (!node.refresh() || !node.isVisibleToUser || !node.isEnabled || node.isCredentialField() ||
                !node.snapshot(target.path, target.id).sameTargetAs(target.nativeNode()) ||
                node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return unavailable
            val raw = node.text.takeUnless { node.isShowingHintText }
            if (raw is android.text.Spanned && raw.getSpans(0, raw.length, android.text.style.CharacterStyle::class.java).isNotEmpty()) return unavailable
            val before = raw?.toString().orEmpty()
            val at = target.selectionStart
            if (at !in 0..before.length || at != target.selectionEnd || before.length > 8000 ||
                (screen.packageName == ActionPolicy.GOOGLE_DOCS && before.isNotEmpty()) || before.take(at).endsWith(text)) return unavailable
            val expected = before.take(at) + text + before.drop(at)
            currentCoroutineContext().ensureActive()
            if (!current() || !node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, expected)
                })) return unavailable
            repeat(6) {
                delay(70)
                if (current() && node.refresh() && node.isFocused && !node.isCredentialField() && node.text?.toString() == expected)
                    return ActionResult(true, "Insertion verified in the plain editor.", insertionVerified = true)
            }
            return ActionResult(true, "Insertion sent but unverified. Check the document, do not repeat.")
        } finally { node.recycle() }
    }

    private fun setText(node: AccessibilityNodeInfo, text: String, screen: ScreenSnapshot, target: ScreenNode): ActionResult {
        if (!node.isEditable) return ActionResult(false, "Target is not an editable field.")
        if (BrowserProfile.isAddressBar(screen.packageName, target) && !isWebAddressOrQuery(text)) {
            return ActionResult(false, "Use only search text or a web URL in the browser address bar.")
        }
        if (node.text?.toString() == text) return ActionResult(true, "The field already contains this text.")
        return result(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
    }

    private fun pressEnter(node: AccessibilityNodeInfo, screen: ScreenSnapshot, target: ScreenNode): ActionResult {
        if (!node.isEditable || !node.isFocused) return ActionResult(false, "Tap the editable field to focus it before using Enter.")
        if (BrowserProfile.isAddressBar(screen.packageName, target) && !isWebAddressOrQuery(node.text?.toString().orEmpty())) {
            return ActionResult(false, "Use only search text or a web URL in the browser address bar.")
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val enter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
            if (node.actionList.any { it.id == enter } && node.performAction(enter)) return result(true)
        }
        return ActionResult(false, "This field does not expose Enter. Use a visible Search or Go button, or ask the user.")
    }

    private fun isWebAddressOrQuery(text: String): Boolean {
        val scheme = browserScheme.find(text.trim())?.value?.lowercase()
        return text.none { it.isISOControl() } && (scheme == null || scheme == "http:" || scheme == "https:")
    }

    /**
     * Scroll chain: the target (or nearest scrollable ancestor) gets the semantic scroll action;
     * if the page exposes no scrollable node, a gesture swipe inside the content area still scrolls.
     */
    private suspend fun scrollWithFallback(screen: ScreenSnapshot, target: ScreenNode?, direction: String, confirmed: Boolean, amount: Float?): ActionResult {
        val scrollAction = when (direction) {
            "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
            else -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
        }
        val horizontal = direction in setOf("left", "right")
        val forward = direction in setOf("down", "right")
        val fallback = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val webContent = screen.observedNodes.filter { it.role.endsWith("WebView") }.maxByOrNull { it.bounds.area }
        val scrollable = screen.observedNodes.filter { it.scrollable && it.enabled }.maxByOrNull { it.bounds.area }
        val start = target ?: webContent?.takeIf { it.scrollable } ?: scrollable
        var gestureBounds = start?.bounds ?: webContent?.bounds
        if (start != null) {
            val node = resolve(screen, start.path) ?: return ActionResult(false, "The scroll target disappeared. Re-observe.")
            try {
                if (!node.snapshot(start.path, start.id).sameTargetAs(start.nativeNode()) || !node.isVisibleToUser) {
                    return ActionResult(false, "The scroll target changed. Re-observe.")
                }
                if (node.performScroll(scrollAction, amount)) return result(true)
                if (!horizontal && node.performScroll(fallback, amount)) return result(true)
                val parent = nearestScrollableParent(node, screen)
                try {
                    if (parent != null && (!node.isScrollable || amount == null || amount == 1f)) {
                        val rect = Rect().also(parent::getBoundsInScreen)
                        if (!rect.isEmpty) gestureBounds = Bounds(rect.left, rect.top, rect.right, rect.bottom)
                        if (parent.performScroll(scrollAction, amount)) return result(true)
                        if (!horizontal && parent.performScroll(fallback, amount)) return result(true)
                    }
                } finally { parent?.recycle() }
            } finally {
                node.recycle()
            }
        }
        val fresh = capture()
        if (!screen.sameWindowAs(fresh) || (target != null && fresh.remap(target) == null)) {
            return ActionResult(false, "The app or scroll target changed. Re-observe.")
        }
        if (confirmed && !screen.sameCompleteScreenAs(fresh)) return ActionResult(false, "The screen changed after approval. Re-observe.")
        if (!ActionPolicy.allowsSwipe(fresh)) return ActionResult(false, "Android did not expose safe scrolling on this screen. Ask the user to scroll.")
        val content = contentArea(fresh)
        val area = gestureBounds?.let { bounds ->
            Rect(bounds.left, bounds.top, bounds.right, bounds.bottom).takeIf {
                it.intersect(content) && it.width() >= resources.displayMetrics.density * 64 &&
                    it.height() >= resources.displayMetrics.density * 64
            }
        } ?: if (gestureBounds != null) return ActionResult(false, "No safe area inside the selected list.") else content
        val length = if (horizontal) area.width() else area.height()
        if (length < resources.displayMetrics.density * 96) return ActionResult(false, "No usable content area for a swipe.")
        val distance = (amount ?: .5f).coerceAtMost(.75f)
        val from = .5f + (if (forward) distance else -distance) / 2f
        val to = 1f - from
        val swiped = if (horizontal) gesture(area.left + area.width() * from, area.exactCenterY(), area.left + area.width() * to, area.exactCenterY(), 320)
        else gesture(area.exactCenterX(), area.top + area.height() * from, area.exactCenterX(), area.top + area.height() * to, 320)
        return result(swiped)
    }

    private fun AccessibilityNodeInfo.performScroll(actionId: Int, amount: Float?): Boolean {
        if (!isVisibleToUser || !isEnabled || isEditable || isCredentialField() ||
            className?.endsWith("SeekBar") == true || actionList.none { it.id == actionId }) return false
        if (amount == null || amount == 1f) return performAction(actionId)
        if (Build.VERSION.SDK_INT < 35 || !isGranularScrollingSupported) return false
        return performAction(actionId, Bundle().apply {
            putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT, amount)
        })
    }

    private fun nearestScrollableParent(node: AccessibilityNodeInfo, screen: ScreenSnapshot): AccessibilityNodeInfo? {
        var parent = node.parent
        while (parent != null) {
            val candidate = parent
            if (candidate.windowId != screen.windowId || candidate.packageName?.toString() != screen.packageName || candidate.isCredentialField()) {
                candidate.recycle()
                return null
            }
            if (candidate.isScrollable && candidate.isVisibleToUser && candidate.isEnabled) return candidate
            parent = candidate.parent
            candidate.recycle()
        }
        return null
    }

    private fun contentArea(screen: ScreenSnapshot): Rect {
        // Keep injected touches in the observed window, away from system gesture edges and other windows.
        val display = Rect((screen.width * .05f).toInt(), (screen.height * .05f).toInt(),
            (screen.width * .95f).toInt(), (screen.height * .95f).toInt())
        val area = Rect(display)
        val rect = Rect()
        val visibleWindows = windows
        try {
            val app = visibleWindows.firstOrNull { it.id == screen.windowId } ?: return Rect()
            app.getBoundsInScreen(rect)
            if (!area.intersect(rect)) return Rect()
            for (window in visibleWindows) {
                if (window.id == app.id || window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                    (window.layer <= app.layer && window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD)) continue
                window.getBoundsInScreen(rect)
                if (!Rect.intersects(area, rect)) continue
                when {
                    rect.top <= area.top && rect.bottom < area.bottom && rect.width() >= area.width() -> area.top = rect.bottom
                    rect.bottom >= area.bottom && rect.top > area.top && rect.width() >= area.width() -> area.bottom = rect.top
                    else -> return Rect()
                }
            }
        } finally { visibleWindows.forEach { it.recycle() } }
        return area
    }

    /** Check beyond the visible node budget before injecting a physical tap. */
    private fun isSafeTapPoint(screen: ScreenSnapshot, x: Float, y: Float): Boolean {
        val root = resolve(screen, emptyList()) ?: return false
        var visited = 0
        fun safe(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (++visited > 6000 || depth > 60) return false
            if (node.isCredentialField()) return !Rect().also(node::getBoundsInScreen).contains(x.toInt(), y.toInt())
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                try { if (!safe(child, depth + 1)) return false } finally { child.recycle() }
            }
            return true
        }
        return try { safe(root, 0) } finally { root.recycle() }
    }

    /** Opening a URL skips browser chrome entirely; the URL is validated by scheme and host. */
    private fun performOpenUrl(action: DeviceAction): ActionResult {
        if (!SettingsStore(this).load().browserDirectOpen) {
            return ActionResult(false, "Direct URL opening is off in Settings. Tap the address bar and use press_enter instead.")
        }
        val uri = Uri.parse(action.url!!).normalizeScheme()
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            clearPendingScreenEvents()
            startActivity(intent)
            ActionResult(true, "Android accepted the URL. Verify the next screen before acting.")
        }.getOrElse { ActionResult(false, "No app can open this URL.") }
    }

    /** Global system navigation does not need a full UI-tree read first. */
    fun performGlobal(action: DeviceAction): ActionResult {
        if (SessionStore.state.value.phase == SessionPhase.Teaching) return ActionResult(false, "Demonstration is read-only.")
        if (!SessionStore.state.value.canUseScreen) return ActionResult(false, "Session stopped.")
        if (!isAccessibilityEnabled()) return ActionResult(false,
            "Accessibility is not working. Ask the user to turn Hand Free off and on in Android Settings → Accessibility.")
        action.validationError()?.let { return ActionResult(false, it) }
        val code = when (action.kind) {
            "home" -> GLOBAL_ACTION_HOME
            "back" -> GLOBAL_ACTION_BACK
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return ActionResult(false, "Unsupported action.")
        }
        clearPendingScreenEvents()
        return result(performGlobalAction(code))
    }

    /** Launching a launchable package is validated by package name, not a screen node. */
    fun performLaunch(action: DeviceAction): ActionResult {
        if (SessionStore.state.value.phase == SessionPhase.Teaching) return ActionResult(false, "Demonstration is read-only.")
        if (!SessionStore.state.value.canUseScreen) return ActionResult(false, "Session stopped.")
        if (apps.isEmpty()) refreshApps()
        if (!isAccessibilityEnabled()) return ActionResult(false,
            "Accessibility is not working. Ask the user to turn Hand Free off and on in Android Settings → Accessibility.")
        action.validationError()?.let { return ActionResult(false, it) }
        val targetPackage = action.packageName.orEmpty()
        val resolvedPackage = targetPackage.takeIf { it in apps }
            ?: resolveLaunchableApp(targetPackage)
            ?: targetPackage.takeIf { it in apps }
            ?: return ActionResult(false, "App is not in the launchable-app list.")
        val intent = packageManager.getLaunchIntentForPackage(resolvedPackage)
            ?: return ActionResult(false, "App cannot be launched.")
        return runCatching {
            clearPendingScreenEvents()
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, "Launch requested; verify the next screen.")
        }.getOrElse { ActionResult(false, "Android did not allow opening this app.") }
    }

    private fun resolve(screen: ScreenSnapshot, path: List<Int>): AccessibilityNodeInfo? {
        var node = rootInActiveWindow ?: return null
        if (node.windowId != screen.windowId || node.packageName?.toString() != screen.packageName) {
            node.recycle()
            return null
        }
        for (index in path) {
            val child = node.getChild(index)
            node.recycle()
            node = child ?: return null
            if (node.packageName?.toString() != screen.packageName || node.windowId != screen.windowId || node.isCredentialField()) {
                node.recycle()
                return null
            }
        }
        return node
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, mirrorX: Float? = null): Boolean {
        currentCoroutineContext().ensureActive()
        if (!SessionStore.state.value.canUseScreen || displayUnavailable()) return false
        overlay.setVisible(false)
        return try {
            // Android has already accepted the stroke; wait for its callback even if the turn is cancelled.
            withContext(NonCancellable) { withTimeoutOrNull(1_500) { dispatchStroke(x1, y1, x2, y2, duration, mirrorX) } == true }
        } finally { overlay.setVisible(true) }
    }

    private suspend fun dispatchStroke(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long, mirrorX: Float?): Boolean =
        suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            val path = Path().apply {
                moveTo(x1, y1)
                if (x1 != x2 || y1 != y2) lineTo(x2, y2)
            }
            val description = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            if (mirrorX != null) description.addStroke(GestureDescription.StrokeDescription(Path().apply {
                moveTo(2 * mirrorX - x1, y1); lineTo(2 * mirrorX - x2, y2)
            }, 0, duration))
            val accepted = dispatchGesture(description.build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (continuation.isActive) continuation.resume(false)
                }
            }, null)
            if (!accepted && continuation.isActive) continuation.resume(false)
        }

    private fun result(success: Boolean) = ActionResult(success,
        if (success) "Android accepted the action. Verify its effect in the next observation." else "Android rejected the action. Choose another target or explain the limitation.")

    private fun displaySize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        return resources.displayMetrics.let { it.widthPixels to it.heightPixels }
    }

    suspend fun captureImage(observed: ScreenSnapshot, live: Boolean = false): ScreenImage = ScreenshotCapture(this, ::capture) { visible ->
        overlay.setVisible(visible)
        numbers.gridVisible(visible)
    }.capture(observed, live)

    fun showNumbers(screen: ScreenSnapshot): String? = if (SessionStore.state.value.canUseScreen &&
        !displayUnavailable() && screen.sameCompleteScreenAs(capture())) numbers.show(screen) else null

    fun takeNumber(number: Int, screen: ScreenSnapshot): ScreenNode? = if (SessionStore.state.value.canUseScreen &&
        !displayUnavailable()) numbers.take(number, screen) else null

    fun clearNumbers() = numbers.clear()

    fun showGrid(map: TargetGrid) = SessionStore.state.value.canUseScreen && map.current(capture(), SystemClock.elapsedRealtime()) && numbers.grid(map)
    fun matchesGrid(map: TargetGrid) = numbers.matches(map)

    private fun isAccessibilityEnabled(): Boolean = feedbackAvailable()

    private fun clearPendingScreenEvents() { screenChanges.tryReceive() }

    suspend fun observeAfterAction(previous: ScreenSnapshot, timeoutMillis: Long): ScreenSnapshot {
        val updated = withTimeoutOrNull(timeoutMillis) {
            var screen: ScreenSnapshot
            do {
                screenChanges.receive()
                while (withTimeoutOrNull(65) { screenChanges.receive() } != null) Unit
                screen = capture()
            } while (screen.packageName == "unavailable" || screen.sameScreenAs(previous))
            screen
        }
        return updated ?: capture()
    }

    companion object {
        private const val MAX_TREE_VISITS = 2_000
        private val browserScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
        private val connection = MutableStateFlow(false)
        val connected = connection.asStateFlow()
        var current: HandFreeAccessibilityService? = null
            private set
    }
}

class AccessibilityDevice : DeviceController {
    private fun service() = HandFreeAccessibilityService.current ?: error("Accessibility সংযোগ বিচ্ছিন্ন হয়েছে। Settings থেকে আবার চালু করুন।")
    fun resolveApp(label: String) = service().resolveLaunchableApp(label)
    fun showNumbers(screen: ScreenSnapshot) = service().showNumbers(screen)
    fun takeNumber(number: Int, screen: ScreenSnapshot) = service().takeNumber(number, screen)
    fun clearNumbers() = HandFreeAccessibilityService.current?.clearNumbers()
    fun showGrid(map: TargetGrid) = service().showGrid(map)
    fun matchesGrid(map: TargetGrid) = service().matchesGrid(map)
    override suspend fun observe() = service().capture()
    override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?) = service().act(action, observed, approval)
    override suspend fun screenshot(observed: ScreenSnapshot) = service().captureImage(observed)
    suspend fun liveFrame(observed: ScreenSnapshot) = service().captureImage(observed, live = true)
    override suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long) = service().observeAfterAction(previous, millis)
    override fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()
    suspend fun navigate(action: DeviceAction) = service().act(action)
}
