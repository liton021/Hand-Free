package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.handfree.app.agent.ActionResult
import com.handfree.app.agent.ActionDecision
import com.handfree.app.agent.ActionPolicy
import com.handfree.app.agent.Bounds
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.DeviceController
import com.handfree.app.agent.ScreenNode
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.agent.ScreenImage
import com.handfree.app.session.SessionStore
import com.handfree.app.session.VoiceSessionService
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
    private var apps: Map<String, String> = emptyMap()
    private var appList = ""
    private val screenChanges = Channel<Unit>(Channel.CONFLATED)

    override fun onServiceConnected() {
        current = this
        connection.value = true
        refreshApps()
        overlay = FloatingAssistant(this)
        scope.launch {
            SessionStore.state.collect { state -> overlay.render(state) }
        }
    }

    // Receiving an event never reads a screen or sends data. It only lets the
    // running agent replace a blind settle delay with a short event wait.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (SessionStore.state.value.active && event != null && event.packageName?.toString() != packageName) {
            screenChanges.trySend(Unit)
        }
    }

    override fun onInterrupt() {
        stopService(Intent(this, VoiceSessionService::class.java))
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            connection.value = false
        }
        stopService(Intent(this, VoiceSessionService::class.java))
        if (::overlay.isInitialized) overlay.close()
        scope.cancel()
        super.onDestroy()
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
        if (!SessionStore.state.value.active) return null
        fun find(): String? = apps.entries.filter { it.value.trim().equals(label, ignoreCase = true) }
            .singleOrNull()?.key
        return find() ?: run {
            refreshApps()
            find()
        }
    }

    private fun foregroundPackage(): String {
        val root = rootInActiveWindow ?: return ""
        return try { root.packageName?.toString().orEmpty() } finally { root.recycle() }
    }

    fun capture(): ScreenSnapshot {
        check(SessionStore.state.value.active) { "কোনো সক্রিয় সেশন নেই।" }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            return ScreenSnapshot("locked", emptyList(), note = "Device is locked. Ask the user to unlock it manually.")
        }
        val root = rootInActiveWindow
            ?: return ScreenSnapshot("unavailable", emptyList(), appList, "No readable window. Try wait, home or launch_app; do not invent targets.")
        try {
            val foreground = root.packageName?.toString().orEmpty()
            if (foreground == packageName) return ScreenSnapshot(foreground, emptyList(), appList,
                "Hand Free is in the foreground. Its content is private. Use launch_app or home to begin.")
            val nodes = mutableListOf<ScreenNode>()
            var visited = 0
            fun walk(node: AccessibilityNodeInfo, path: List<Int>) {
                if (++visited > 1400 || nodes.size >= 120 || path.size > 25 || !node.isVisibleToUser) return
                val bounds = Rect().also(node::getBoundsInScreen)
                val label = if (node.isPassword) "[password hidden]" else listOfNotNull(
                    node.text?.toString(), node.contentDescription?.toString(), node.hintText?.toString(),
                ).distinct().joinToString(" / ").take(180)
                if (label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable) {
                    nodes += ScreenNode(
                        id = nodes.size + 1,
                        label = label,
                        viewId = node.viewIdResourceName.orEmpty(),
                        role = node.className?.toString().orEmpty(),
                        bounds = Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        enabled = node.isEnabled,
                        password = node.isPassword,
                        checked = node.isChecked,
                        path = path,
                    )
                }
                if (node.isPassword) return
                for (index in 0 until node.childCount) {
                    if (nodes.size >= 120 || visited > 1400) break
                    val child = node.getChild(index) ?: continue
                    try { walk(child, path + index) } finally { child.recycle() }
                }
            }
            walk(root, emptyList())
            val (width, height) = displaySize()
            return ScreenSnapshot(foreground, nodes, appList,
                if (nodes.size >= 120) "Screen truncated to 120 nodes. Scroll to reveal other content." else "", width, height)
        } finally { root.recycle() }
    }

    suspend fun act(action: DeviceAction, observed: ScreenSnapshot): ActionResult {
        if (!SessionStore.state.value.active) return ActionResult(false, "Session stopped.")
        action.validationError()?.let { return ActionResult(false, it) }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return ActionResult(false, "Device is locked.")
        if (action.kind == "wait") {
            delay(1200)
            return ActionResult(true, "Waited for the screen to settle.")
        }
        if (action.kind in GLOBAL_KINDS) return performGlobal(action)
        if (action.kind == "launch_app") return performLaunch(action)
        val fresh = capture()
        if (fresh.token != observed.token) return ActionResult(false, "Screen changed. Re-observe and choose a new action; no action was performed.")
        if (ActionPolicy.decide(action, fresh) == ActionDecision.Block) return ActionResult(false, "Screen or target is protected.")
        if (fresh.packageName == packageName || fresh.packageName == "unavailable" || fresh.packageName.isBlank()) {
            return ActionResult(false, "No readable app is available for this action.")
        }
        val target = if (action.kind == "scroll" && action.nodeId == null) fresh.nodes.firstOrNull { it.scrollable }
            else fresh.nodes.firstOrNull { it.id == action.nodeId }
        if (action.kind == "scroll" && action.nodeId == null && target == null) {
            val (width, height) = displaySize()
            val horizontal = action.direction in setOf("left", "right")
            val forward = action.direction in setOf("down", "right")
            val from = if (forward) 0.68f else 0.32f
            val to = 1f - from
            clearPendingScreenEvents()
            overlay.setVisible(false)
            return try {
                result(if (horizontal) gesture(width * from, height / 2f, width * to, height / 2f, 260)
                    else gesture(width / 2f, height * from, width / 2f, height * to, 260))
            } finally { overlay.setVisible(true) }
        }
        if (action.kind !in setOf("swipe", "tap_point") && target == null) return ActionResult(false, "Target is absent. Use an ID from the new observation.")
        if (target?.password == true || target?.enabled == false) return ActionResult(false, "Target is protected or disabled.")
        clearPendingScreenEvents()
        overlay.setVisible(false)
        try {
            if (action.kind == "swipe" || action.kind == "tap_point") {
                val (width, height) = displaySize()
                if (action.kind == "tap_point") {
                    val x = action.x!! * width
                    val y = action.y!! * height
                    if (fresh.nodes.any { it.password && x >= it.bounds.left && x <= it.bounds.right && y >= it.bounds.top && y <= it.bounds.bottom }) {
                        return ActionResult(false, "Password fields cannot be tapped by coordinates.")
                    }
                    return result(gesture(x, y, x, y, 70))
                }
                return result(gesture(action.startX!! * width, action.startY!! * height,
                    action.endX!! * width, action.endY!! * height, 400))
            }
            val node = resolve(target!!.path) ?: return ActionResult(false, "Target disappeared. Re-observe.")
            try {
                return when (action.kind) {
                    "tap", "long_press" -> {
                        val semantic = if (action.kind == "tap") AccessibilityNodeInfo.ACTION_CLICK else AccessibilityNodeInfo.ACTION_LONG_CLICK
                        if (clickWithParents(node, semantic)) result(true) else {
                            val rect = Rect().also(node::getBoundsInScreen)
                            if (rect.isEmpty) ActionResult(false, "Target has no tappable bounds.") else result(gesture(
                                rect.exactCenterX(), rect.exactCenterY(), rect.exactCenterX(), rect.exactCenterY(),
                                if (action.kind == "tap") 70 else 650,
                            ))
                        }
                    }
                    "type_text" -> {
                        if (!node.isEditable || node.isPassword) ActionResult(false, "Target is not an editable, unprotected field.")
                        else if (action.text.orEmpty().any { it == '\n' || it == '\r' }) ActionResult(false, "Newline submission is unsupported. Use the visible submit button separately.")
                        else result(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.text)
                        }))
                    }
                    "scroll" -> {
                        val scrollAction = when (action.direction) {
                            "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
                            "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
                            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
                            else -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
                        }
                        val fallback = if (action.direction in setOf("down", "right")) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        result(node.performAction(scrollAction) || node.performAction(fallback))
                    }
                    else -> ActionResult(false, "Unsupported action.")
                }
            } finally { node.recycle() }
        } finally { overlay.setVisible(true) }
    }

    /** Global system navigation does not need a full UI-tree read first. */
    fun performGlobal(action: DeviceAction): ActionResult {
        if (!SessionStore.state.value.active) return ActionResult(false, "Session stopped.")
        action.validationError()?.let { return ActionResult(false, it) }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return ActionResult(false, "Device is locked.")
        val code = when (action.kind) {
            "home" -> GLOBAL_ACTION_HOME
            "back" -> GLOBAL_ACTION_BACK
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return ActionResult(false, "Unsupported action.")
        }
        if (ActionPolicy.decide(action, ScreenSnapshot(foregroundPackage(), emptyList())) == ActionDecision.Block) {
            return ActionResult(false, "Screen or target is protected.")
        }
        clearPendingScreenEvents()
        return result(performGlobalAction(code))
    }

    /** Launching a launchable package is validated by package name, not a screen node. */
    fun performLaunch(action: DeviceAction): ActionResult {
        if (!SessionStore.state.value.active) return ActionResult(false, "Session stopped.")
        action.validationError()?.let { return ActionResult(false, it) }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return ActionResult(false, "Device is locked.")
        if (ActionPolicy.decide(action, ScreenSnapshot(foregroundPackage(), emptyList())) == ActionDecision.Block) {
            return ActionResult(false, "Screen or target is protected.")
        }
        val targetPackage = action.packageName.orEmpty()
        if (targetPackage !in apps) refreshApps()
        if (targetPackage !in apps) return ActionResult(false, "App is not in the launchable-app list.")
        val intent = packageManager.getLaunchIntentForPackage(targetPackage)
            ?: return ActionResult(false, "App cannot be launched.")
        return runCatching {
            clearPendingScreenEvents()
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, "Launch requested; verify the next screen.")
        }.getOrElse { ActionResult(false, "Android did not allow opening this app.") }
    }

    private fun resolve(path: List<Int>): AccessibilityNodeInfo? {
        var node = rootInActiveWindow ?: return null
        for (index in path) {
            val child = node.getChild(index)
            node.recycle()
            node = child ?: return null
        }
        return node
    }

    private fun clickWithParents(node: AccessibilityNodeInfo, action: Int): Boolean {
        if (node.performAction(action)) return true
        var parent = node.parent
        repeat(5) {
            val currentParent = parent ?: return false
            val clicked = currentParent.isEnabled && currentParent.performAction(action)
            parent = if (clicked) null else currentParent.parent
            currentParent.recycle()
            if (clicked) return true
        }
        parent?.recycle()
        return false
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): Boolean =
        suspendCancellableCoroutine { continuation ->
            val path = Path().apply {
                moveTo(x1, y1)
                if (x1 != x2 || y1 != y2) lineTo(x2, y2)
            }
            val description = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
            val accepted = dispatchGesture(description, object : GestureResultCallback() {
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

    suspend fun captureImage(observed: ScreenSnapshot): ScreenImage = ScreenshotCapture(this, ::capture) { visible ->
        overlay.setVisible(visible)
    }.capture(observed)

    private fun clearPendingScreenEvents() { screenChanges.tryReceive() }

    suspend fun observeAfterAction(previous: ScreenSnapshot, timeoutMillis: Long): ScreenSnapshot {
        val updated = withTimeoutOrNull(timeoutMillis) {
            var screen: ScreenSnapshot
            do {
                screenChanges.receive()
                while (withTimeoutOrNull(65) { screenChanges.receive() } != null) Unit
                screen = capture()
            } while (screen.packageName == "unavailable" || screen.token == previous.token)
            screen
        }
        return updated ?: capture()
    }

    companion object {
        private val GLOBAL_KINDS = setOf("home", "back", "recents", "notifications")
        private val connection = MutableStateFlow(false)
        val connected = connection.asStateFlow()
        var current: HandFreeAccessibilityService? = null
            private set
    }
}

class AccessibilityDevice : DeviceController {
    private fun service() = HandFreeAccessibilityService.current ?: error("Accessibility সংযোগ বিচ্ছিন্ন হয়েছে। Settings থেকে আবার চালু করুন।")
    fun resolveApp(label: String) = service().resolveLaunchableApp(label)
    override suspend fun observe() = service().capture()
    override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot) = service().act(action, observed)
    override suspend fun screenshot(observed: ScreenSnapshot) = service().captureImage(observed)
    override suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long) = service().observeAfterAction(previous, millis)
    suspend fun performGlobal(action: DeviceAction) = service().performGlobal(action)
    suspend fun performLaunch(action: DeviceAction) = service().performLaunch(action)
}
