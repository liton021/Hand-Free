package com.handfree.app.accessibility

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.handfree.app.agent.*
import com.handfree.app.data.*
import com.handfree.app.session.*
import kotlinx.coroutines.flow.MutableStateFlow

@Suppress("DEPRECATION")
fun Context.versionOf(app: String): Long = runCatching {
    val info = packageManager.getPackageInfo(app, 0)
    if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
}.getOrDefault(-1L)

/** A separate, explicit, disconnected teaching session. Unreviewed steps stay in RAM. */
object Demonstration {
    val draft = MutableStateFlow<LearnedPath?>(null)
    private var previous: ScreenSnapshot? = null
    private var candidate: LearnedTap? = null
    private var sourceScreen: ScreenSnapshot? = null
    private var clickedAt = 0L

    fun start() {
        check(!SessionStore.state.value.active && HandFreeAccessibilityService.current != null)
        draft.value = null
        previous = null
        candidate = null
        sourceScreen = null
        SessionStore.begin(SessionPhase.Teaching)
    }

    fun stop() {
        if (SessionStore.state.value.phase != SessionPhase.Teaching) return
        previous = null
        candidate = null
        sourceScreen = null
        clickedAt = 0L
        SessionStore.finish()
    }

    fun discard() {
        stop()
        draft.value = null
        previous = null
        candidate = null
        sourceScreen = null
    }

    fun removeLast() {
        draft.value = draft.value?.let { it.copy(steps = it.steps.dropLast(1)).takeIf { path -> path.steps.isNotEmpty() } }
    }

    fun observe(context: Context, screen: ScreenSnapshot) {
        if (SessionStore.state.value.phase != SessionPhase.Teaching) return
        if (!LearnedPath.allowed(screen)) { previous = null; candidate = null; sourceScreen = null; return }
        val before = sourceScreen
        val step = candidate
        val path = draft.value
        if (step != null && before != null && before.packageName == screen.packageName && !before.sameScreenAs(screen) &&
            android.os.SystemClock.elapsedRealtime() - clickedAt <= 2500) {
            val version = context.versionOf(screen.packageName)
            val old = path ?: LearnedPath(screen.packageName, version, context.resources.configuration.locales.toLanguageTags(), emptyList())
            val target = screen.nodes.firstOrNull { n -> !n.editable && !n.password && safeNote(n.label, 64) &&
                before.nodes.none { it.label == n.label } }?.label
            if (old.app == screen.packageName && version >= 0 && version == old.version && old.steps.size < 16 && target != null) {
                draft.value = old.copy(steps = old.steps + step.copy(expected = target))
                SessionStore.partial("${old.steps.size + 1}টি ধাপ · শেষ হলে থামান")
                candidate = null
                sourceScreen = null
            }
        }
        if (before != null && before.packageName != screen.packageName) { candidate = null; sourceScreen = null }
        previous = screen
    }

    fun click(source: AccessibilityNodeInfo) {
        candidate = null
        sourceScreen = null
        val screen = previous ?: return
        if (SessionStore.state.value.phase != SessionPhase.Teaching || source.packageName?.toString() != screen.packageName ||
            source.isCredentialField() || source.isEditable || !source.isEnabled) return
        val rect = android.graphics.Rect().also(source::getBoundsInScreen)
        val node = screen.nodes.singleOrNull { it.clickable && it.enabled && !it.editable && !it.password &&
            it.role == source.className?.toString() && it.viewId == source.viewIdResourceName.orEmpty() &&
            it.bounds == Bounds(rect.left, rect.top, rect.right, rect.bottom) } ?: return
        if (!safeNote(node.label, 64) || node.viewId.length > 160 || node.role.length > 120) return
        val step = LearnedTap(node.label, node.role, node.viewId)
        if (screen.observedNodes.count(step::matches) != 1 || ActionPolicy.assess(DeviceAction("tap", node.label, node.id), screen).risk != ActionRisk.Auto) return
        candidate = step
        clickedAt = android.os.SystemClock.elapsedRealtime()
        sourceScreen = screen
    }
}
