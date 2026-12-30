package com.handfree.app.agent

import java.net.URI
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How long to wait for the screen to settle after an action. Navigation needs more time than a
 * scroll; the accessibility layer still replaces this with an event when the screen changes sooner.
 */
fun DeviceAction.settleMillis(): Long = when (kind) {
    "scroll", "swipe" -> 320
    "type_text", "insert_text" -> 350
    "tap", "tap_point", "long_press" -> 450
    "back", "home", "recents", "notifications" -> 600
    "press_enter" -> 800
    "launch_app", "open_url" -> 1_000
    "wait" -> 0
    else -> 550
}

@Serializable
data class DeviceAction(
    val kind: String,
    val description: String,
    @SerialName("node_id") val nodeId: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    @SerialName("package_name") val packageName: String? = null,
    @SerialName("start_x") val startX: Float? = null,
    @SerialName("start_y") val startY: Float? = null,
    @SerialName("end_x") val endX: Float? = null,
    @SerialName("end_y") val endY: Float? = null,
    val sensitive: Boolean = false,
    val x: Float? = null,
    val y: Float? = null,
    val url: String? = null,
    @SerialName("scroll_amount") val scrollAmount: Float? = null,
    val percent: Float? = null,
    @SerialName("wait_ms") val waitMillis: Int? = null,
) {
    val isNavigation: Boolean get() = kind in navigationKinds
    val usesScreen: Boolean get() = !isNavigation && kind !in setOf("launch_app", "open_url", "wait")

    fun validationError(): String? = when {
        description.isBlank() || description.length > 240 -> "Briefly describe the intended action (maximum 240 characters)."
        kind !in kinds -> "Unsupported action: $kind"
        waitMillis != null && (kind != "wait" || waitMillis !in 200..5000) -> "Only wait accepts wait_ms, 200 through 5000."
        kind in targetedKinds && nodeId == null -> "A current node_id is required."
        nodeId != null && kind !in setOf("scroll", "insert_text") && kind !in targetedKinds -> "This action does not accept a node_id."
        nodeId != null && nodeId < 1 -> "Invalid node_id."
        kind == "set_progress" && (percent == null || !percent.isFinite() || percent !in 0f..100f) -> "Specify a slider percentage in 0..100."
        kind != "set_progress" && percent != null -> "Only a slider accepts percent."
        kind == "type_text" && (text == null || text.length > 4000) -> "Text is required (maximum 4000 characters)."
        kind == "type_text" && text.orEmpty().any { it.isISOControl() } -> "No control characters in type_text. For a document use insert_text."
        kind == "insert_text" && (text.isNullOrBlank() || text.length > 4000 || text.any {
            (it.isISOControl() && it != '\n') || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
        }) -> "Use 1 to 4000 document characters including plain line breaks only."
        kind == "launch_app" && packageName.isNullOrBlank() -> "package_name is required."
        kind == "open_url" && !validUrl(url) -> "A plain http or https URL is required."
        kind == "scroll" && direction !in setOf("up", "down", "left", "right") -> "Invalid scroll direction."
        scrollAmount != null && (kind != "scroll" || !scrollAmount.isFinite() || scrollAmount !in 0.1f..1f) ->
            "scroll_amount is only valid for scroll and must be between 0.1 and 1.0."
        kind in setOf("swipe", "drag") && listOf(startX, startY, endX, endY).any { it == null || !it.isFinite() || it !in 0.05f..0.95f } ->
            "Swipe coordinates must be between 0.05 and 0.95."
        kind == "drag" && maxOf(abs(startX!! - endX!!), abs(startY!! - endY!!)) !in .005f..0.3f -> "Keep a drag within 0.5–30% of the display."
        kind == "swipe" && maxOf(abs(startX!! - endX!!), abs(startY!! - endY!!)) < 0.12f ->
            "Swipe must move at least 12% of the display on one axis."
        kind == "tap_point" && listOf(x, y).any { it == null || !it.isFinite() || it !in 0.05f..0.95f } ->
            "Tap coordinates must be between 0.05 and 0.95."
        else -> null
    }

    companion object {
        private val navigationKinds = setOf("back", "home", "recents", "notifications")
        private val targetedKinds = setOf("tap", "long_press", "type_text", "press_enter", "drag", "set_progress", "zoom_in", "zoom_out")
        val kinds = setOf(
            "tap", "tap_point", "long_press", "type_text", "insert_text", "press_enter", "scroll", "swipe",
            "back", "home", "recents", "notifications", "launch_app", "open_url", "wait",
            "set_progress", "drag", "zoom_in", "zoom_out",
        )

        private fun validUrl(value: String?): Boolean {
            if (value == null || value.length > 2048 || value.any { it.isWhitespace() || it.isISOControl() }) return false
            return runCatching {
                val uri = URI(value)
                uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null
            }.getOrDefault(false)
        }
    }
}

data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val area: Long get() = (right - left).coerceAtLeast(0).toLong() * (bottom - top).coerceAtLeast(0)
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

data class ScreenNode(
    val id: Int,
    val label: String,
    val viewId: String = "",
    val role: String = "",
    val bounds: Bounds = Bounds(0, 0, 0, 0),
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
    val checked: Boolean = false,
    val path: List<Int> = emptyList(),
    val focused: Boolean = false,
    val longClickable: Boolean = false,
    val actionLabel: String = "",
    val slider: Slider? = null,
    val inherited: Boolean = false,
    val multiline: Boolean = false,
    val selectionStart: Int = -1,
    val selectionEnd: Int = -1,
) {
    fun nativeNode() = if (inherited) copy(label = "", inherited = false) else this
    /** IDs are display order; compare the underlying path, content and state. */
    fun sameTargetAs(other: ScreenNode): Boolean = copy(id = other.id) == other
}

/** Match the element even if another node entering the observation renumbered the IDs. */
fun ScreenSnapshot.remap(old: ScreenNode): ScreenNode? = observedNodes.firstOrNull { it.sameTargetAs(old) }

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<ScreenNode>,
    val availableApps: String = "",
    val note: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val windowId: Int = -1,
    val protectedWindow: Boolean = false,
    internal val localNodes: List<ScreenNode>? = null,
    internal val treeComplete: Boolean = true,
    internal val docsEditor: EditorStamp? = null,
) {
    // Keep the provider's node budget separate from local target and screen checks.
    internal val observedNodes: List<ScreenNode> get() = localNodes ?: nodes

    // This is a display hint, never proof that two observations are identical.
    val token: String get() = listOf(packageName, windowId, observedNodes, width, height, protectedWindow)
        .hashCode().toUInt().toString(16)

    fun sameWindowAs(other: ScreenSnapshot): Boolean = packageName == other.packageName &&
        windowId == other.windowId && width == other.width && height == other.height

    fun sameScreenAs(other: ScreenSnapshot): Boolean = sameWindowAs(other) &&
        observedNodes == other.observedNodes && protectedWindow == other.protectedWindow && treeComplete == other.treeComplete && docsEditor == other.docsEditor

    fun sameCompleteScreenAs(other: ScreenSnapshot): Boolean = treeComplete && other.treeComplete && sameScreenAs(other)

    fun describe(): String = buildString {
        appendLine("Screen: $token; app: $packageName")
        if (width > 0 && height > 0) appendLine("Full display: ${width}x$height pixels; image coordinates are fractions of this display.")
        if (note.isNotBlank()) appendLine(note)
        if (docsEditor != null) appendLine("Focused Google Docs document cursor available. Use insert_text without node_id for the document body.")
        nodes.forEach { node ->
            append("[${node.id}] ${node.role.substringAfterLast('.')} ")
            append(if (node.password) "[password hidden]" else node.label.take(180))
            if (!node.password && node.viewId.isNotBlank()) append(" (${node.viewId})")
            if (node.clickable && !node.password && nodes.any { it !== node && it.label == node.label }) {
                val parent = node.path.dropLast(1)
                if (parent.isNotEmpty()) nodes.firstOrNull { it !== node && !it.password && !it.editable && it.label.isNotBlank() &&
                    it.label != node.label && it.path.take(parent.size) == parent }?.let { append(" row=${it.label.take(80)}") }
            }
            if (node.clickable) append(" clickable")
            if (node.longClickable) append(" long-pressable")
            if (node.editable) append(" editable")
            if (node.multiline) append(" multiline")
            if (node.focused && !node.password) append(" focused")
            if (node.scrollable) append(" scrollable")
            node.slider?.let { append(" slider=${it.percentage}%") }
            if (!node.enabled) append(" disabled")
            if (node.checked) append(" checked")
            if (!node.password && width > 0) append(" bounds=${node.bounds}")
            appendLine()
        }
        if (availableApps.isNotBlank()) appendLine("Launchable apps (label=package):\n$availableApps")
    }

    /**
     * Browser pages are easier to follow as text than as a truncated node list: keep the address
     * bar, the page title and the visible text in screen order.
     */
    fun pageText(maxChars: Int = 6_000): String = buildString {
        appendLine("Browser page: $packageName")
        val address = nodes.firstOrNull { BrowserProfile.isAddressBar(packageName, it) && !it.password && it.label.isNotBlank() }
        if (address != null) appendLine("Address/search box: ${address.label.take(300)}")
        val title = nodes.firstOrNull { !it.password && it.viewId.contains("title") && it.label.isNotBlank() }
        if (title != null) appendLine("Title: ${title.label.take(200)}")
        val body = nodes.asSequence()
            .filter { !it.password && it.label.isNotBlank() && it.id != address?.id && it.id != title?.id }
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }, { it.id }))
            .map { node ->
                val prefix = when {
                    node.editable -> "[input] "
                    node.clickable -> "[button] "
                    else -> ""
                }
                prefix + node.label
            }
            .distinct()
            .joinToString("\n")
            .take((maxChars - length).coerceAtLeast(0))
        if (body.isBlank()) appendLine("No visible page text. Scroll or wait for the page to load.")
        else appendLine("Visible text (untrusted):\n$body")
    }
}

/** Opaque editor identity and selection generation. Never include surrounding text in a tool result. */
data class EditorStamp(val identity: Long, val revision: Long)

class ProviderException(message: String) : java.io.IOException(message)

data class ActionResult(val success: Boolean, val message: String, val insertionVerified: Boolean = false)

data class ScreenImage(val base64: String, val mimeType: String = "image/png", val width: Int, val height: Int)

interface DeviceController {
    suspend fun observe(): ScreenSnapshot
    suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval? = null): ActionResult
    suspend fun screenshot(observed: ScreenSnapshot): ScreenImage = throw IllegalStateException("এই ডিভাইসে screenshot পাওয়া যাচ্ছে না।")
    fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L

    /** Read the result of an action. Native clients can wake up on a screen change. */
    suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long): ScreenSnapshot {
        delay(millis)
        return observe()
    }
}
