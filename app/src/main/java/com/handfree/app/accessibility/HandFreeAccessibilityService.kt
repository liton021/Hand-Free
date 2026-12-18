package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.handfree.app.agent.ActionResult
import com.handfree.app.agent.Bounds
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.DeviceController
import com.handfree.app.agent.ScreenNode
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.session.SessionStore
import com.handfree.app.session.VoiceSessionService
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

@Suppress("DEPRECATION")
class HandFreeAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var overlay: LinearLayout? = null
    private var overlayStatus: TextView? = null
    private var overlayApproval: LinearLayout? = null
    private var apps: Map<String, String> = emptyMap()

    override fun onServiceConnected() {
        current = this
        connection.value = true
        refreshApps()
        scope.launch {
            SessionStore.state.collect { state ->
                if (state.active) {
                    showOverlay()
                    overlayStatus?.text = state.confirmation?.let { "এই কাজটি করব?\n$it" } ?: state.phase.label
                    overlayApproval?.visibility = if (state.confirmation != null) View.VISIBLE else View.GONE
                } else removeOverlay()
            }
        }
    }

    // Receiving an event never reads a screen or sends data. The running agent requests observations.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        stopService(Intent(this, VoiceSessionService::class.java))
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            connection.value = false
        }
        stopService(Intent(this, VoiceSessionService::class.java))
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(intent, 0)
            .distinctBy { it.activityInfo.packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
    }

    fun capture(): ScreenSnapshot {
        check(SessionStore.state.value.active) { "কোনো সক্রিয় সেশন নেই।" }
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            return ScreenSnapshot("locked", emptyList(), note = "Device is locked. Ask the user to unlock it manually.")
        }
        val appList = apps.entries.sortedBy { it.value.lowercase() }.take(100)
            .joinToString("\n") { "${it.value.take(60)}=${it.key}" }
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
            return ScreenSnapshot(foreground, nodes, appList,
                if (nodes.size >= 120) "Screen truncated to 120 nodes. Scroll to reveal other content." else "")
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
        if (action.kind == "launch_app") {
            refreshApps()
            if (action.packageName !in apps) return ActionResult(false, "App is not in the launchable-app list.")
            val intent = packageManager.getLaunchIntentForPackage(action.packageName.orEmpty())
                ?: return ActionResult(false, "App cannot be launched.")
            return runCatching {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ActionResult(true, "Launch requested; verify the next screen.")
            }.getOrElse { ActionResult(false, "Android did not allow opening this app.") }
        }
        val global = when (action.kind) {
            "home" -> GLOBAL_ACTION_HOME
            "back" -> GLOBAL_ACTION_BACK
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> null
        }
        if (global != null) return result(performGlobalAction(global))

        val fresh = capture()
        if (fresh.token != observed.token) return ActionResult(false, "Screen changed. Re-observe and choose a new action; no action was performed.")
        val target = if (action.kind == "scroll" && action.nodeId == null) fresh.nodes.firstOrNull { it.scrollable }
            else fresh.nodes.firstOrNull { it.id == action.nodeId }
        if (action.kind != "swipe" && target == null) return ActionResult(false, "Target is absent. Use an ID from the new observation.")
        if (target?.password == true || target?.enabled == false) return ActionResult(false, "Target is protected or disabled.")
        overlay?.visibility = View.INVISIBLE
        try {
            if (action.kind == "swipe") {
                val size = resources.displayMetrics
                return result(gesture(action.startX!! * size.widthPixels, action.startY!! * size.heightPixels,
                    action.endX!! * size.widthPixels, action.endY!! * size.heightPixels, 400))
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
        } finally { overlay?.visibility = View.VISIBLE }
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

    private fun showOverlay() {
        if (overlay != null) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(204, 217, 245))
            }
            elevation = dp(6).toFloat()
        }
        overlayStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(23, 39, 70))
            gravity = Gravity.CENTER
            maxWidth = dp(150)
            maxLines = 5
        }.also(panel::addView)
        overlayApproval = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            listOf("হ্যাঁ" to true, "না" to false).forEach { (label, approved) ->
                addView(Button(this@HandFreeAccessibilityService).apply {
                    text = label
                    minWidth = dp(48)
                    minHeight = dp(48)
                    setOnClickListener { SessionStore.resolveApproval(approved) }
                })
            }
        }.also(panel::addView)
        panel.addView(Button(this).apply {
            text = "থামান"
            contentDescription = "Hand Free সেশন থামান"
            setTextColor(Color.rgb(50, 101, 219))
            minHeight = dp(48)
            setOnClickListener { stopService(Intent(this@HandFreeAccessibilityService, VoiceSessionService::class.java)) }
        })
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(8); y = dp(80) }
        runCatching { getSystemService(WindowManager::class.java).addView(panel, params) }
            .onSuccess { overlay = panel }
    }

    private fun removeOverlay() {
        overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null
        overlayStatus = null
        overlayApproval = null
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private val connection = MutableStateFlow(false)
        val connected = connection.asStateFlow()
        var current: HandFreeAccessibilityService? = null
            private set
    }
}

class AccessibilityDevice : DeviceController {
    private fun service() = HandFreeAccessibilityService.current ?: error("Accessibility সংযোগ বিচ্ছিন্ন হয়েছে। Settings থেকে আবার চালু করুন।")
    override suspend fun observe() = service().capture()
    override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot) = service().act(action, observed)
}
