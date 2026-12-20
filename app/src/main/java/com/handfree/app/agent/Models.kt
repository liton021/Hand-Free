package com.handfree.app.agent

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import java.net.URI

/**
 * How long to wait for the screen to settle after an action. Navigation needs more time than a
 * scroll; the accessibility layer still replaces this with an event when the screen changes sooner.
 */
fun DeviceAction.settleMillis(): Long = when (kind) {
    "scroll", "swipe" -> 320
    "type_text" -> 350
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
) {
    fun validationError(): String? = when {
        description.isBlank() || description.length > 240 -> "Briefly describe the intended action (maximum 240 characters)."
        kind !in kinds -> "Unsupported action: $kind"
        kind in setOf("tap", "long_press", "type_text", "press_enter") && nodeId == null -> "A current node_id is required."
        nodeId != null && nodeId < 1 -> "Invalid node_id."
        kind == "type_text" && (text == null || text.length > 4000) -> "Text is required (maximum 4000 characters)."
        kind == "launch_app" && packageName.isNullOrBlank() -> "package_name is required."
        kind == "open_url" && !validUrl(url) -> "A plain http or https URL is required."
        kind == "scroll" && direction !in setOf("up", "down", "left", "right") -> "Invalid scroll direction."
        kind == "swipe" && listOf(startX, startY, endX, endY).any { it == null || !it.isFinite() || it !in 0.05f..0.95f } ->
            "Swipe coordinates must be between 0.05 and 0.95."
        kind == "tap_point" && listOf(x, y).any { it == null || !it.isFinite() || it !in 0.01f..0.99f } ->
            "Tap coordinates must be between 0.01 and 0.99."
        else -> null
    }

    companion object {
        val kinds = setOf(
            "tap", "tap_point", "long_press", "type_text", "press_enter", "scroll", "swipe",
            "back", "home", "recents", "notifications", "launch_app", "open_url", "wait",
        )

        private fun validUrl(value: String?): Boolean {
            if (value == null || value.length > 2048 || value.any { it.isWhitespace() || it.isISOControl() }) return false
            return runCatching {
                val uri = URI(value)
                uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrBlank()
            }.getOrDefault(false)
        }
    }
}

data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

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
) {
    /** Strict identity: the same element in the same place. */
    fun sameTargetAs(other: ScreenNode?): Boolean = other != null &&
        label == other.label && role == other.role && viewId == other.viewId &&
        bounds == other.bounds && password == other.password

    /** Loose identity for a page that reflowed around an unchanged element. */
    fun looksLike(other: ScreenNode?): Boolean = other != null &&
        label == other.label && role == other.role && viewId == other.viewId && password == other.password
}

/**
 * Find the same element in a fresh observation. Dynamic screens (browsers, feeds) renumber node
 * IDs, so an exact ID match is checked first, then a unique identity match. Ambiguity is rejected.
 */
fun ScreenSnapshot.remap(old: ScreenNode): ScreenNode? {
    nodes.firstOrNull { it.id == old.id && it.sameTargetAs(old) }?.let { return it }
    val candidates = nodes.filter { it.looksLike(old) }
    return candidates.singleOrNull()
}

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<ScreenNode>,
    val availableApps: String = "",
    val note: String = "",
    val width: Int = 0,
    val height: Int = 0,
) {
    // Stable hash of the current screen, shown to the model and used for screenshot consistency.
    val token: String get() = (packageName + nodes.toString() + note + width + height).hashCode().toUInt().toString(16)

    /**
     * Same screen for a screenshot: same app and same set of visible elements in the same places.
     * Node order can change on dynamic pages without the screen being different.
     */
    fun sameScreenAs(other: ScreenSnapshot): Boolean = packageName == other.packageName &&
        width == other.width && height == other.height &&
        nodes.size == other.nodes.size &&
        nodes.zip(other.nodes).all { (a, b) -> a.label == b.label && a.viewId == b.viewId && a.role == b.role && a.bounds == b.bounds }

    fun describe(): String = buildString {
        appendLine("Screen: $token; app: $packageName")
        if (width > 0 && height > 0) appendLine("Full display: ${width}x$height pixels; image coordinates are fractions of this display.")
        if (note.isNotBlank()) appendLine(note)
        nodes.forEach { node ->
            append("[${node.id}] ${node.role.substringAfterLast('.')} ")
            append(if (node.password) "[password hidden]" else node.label.take(180))
            if (!node.password && node.viewId.isNotBlank()) append(" (${node.viewId})")
            if (node.clickable) append(" clickable")
            if (node.editable) append(" editable")
            if (node.scrollable) append(" scrollable")
            if (!node.enabled) append(" disabled")
            if (node.checked) append(" checked")
            if (!node.password && width > 0) append(" bounds=${node.bounds}")
            appendLine()
        }
        if (availableApps.isNotBlank()) appendLine("Launchable apps (label=package):\n$availableApps")
    }

    /**
     * Browser pages are easier to follow as text than as a truncated node list: keep the address
     * bar, the page title and the visible text in tree (reading) order.
     */
    fun pageText(maxChars: Int = 6_000): String = buildString {
        appendLine("Browser page: $packageName")
        val address = nodes.firstOrNull { it.editable && it.label.isNotBlank() }
        if (address != null) appendLine("Address/search box: ${address.label.take(300)}")
        val title = nodes.firstOrNull { it.viewId.contains("title") && it.label.isNotBlank() }
        if (title != null) appendLine("Title: ${title.label.take(200)}")
        val body = nodes.asSequence()
            .filter { !it.password && it.label.isNotBlank() && it.id != address?.id && it.id != title?.id }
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

@Serializable
data class ChatMessage(
    val role: String,
    val content: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @Transient val image: ScreenImage? = null,
    @Transient val providerParts: JsonArray? = null,
)

@Serializable
data class ToolCall(val id: String, val type: String = "function", val function: ToolFunction, @Transient val providerId: String? = null)

@Serializable
data class ToolFunction(val name: String, val arguments: String)

data class ActionResult(val success: Boolean, val message: String)

data class ScreenImage(val base64: String, val mimeType: String = "image/png", val width: Int, val height: Int)

data class ScreenInspection(val screenToken: String, val description: String, val image: ScreenImage? = null)

fun interface ScreenInspector {
    suspend fun inspect(question: String, screen: ScreenSnapshot): ScreenInspection
}

fun interface AgentModel {
    suspend fun next(messages: List<ChatMessage>): ChatMessage
}

/** Text can be previewed while the provider assembles a complete tool turn. */
interface StreamingAgentModel : AgentModel {
    suspend fun streamNext(messages: List<ChatMessage>, onText: (String) -> Unit): ChatMessage

    override suspend fun next(messages: List<ChatMessage>): ChatMessage = streamNext(messages) {}
}

interface DeviceController {
    suspend fun observe(): ScreenSnapshot
    suspend fun execute(action: DeviceAction, observed: ScreenSnapshot): ActionResult
    suspend fun screenshot(observed: ScreenSnapshot): ScreenImage = throw IllegalStateException("এই ডিভাইসে screenshot পাওয়া যাচ্ছে না।")

    /** Read the result of an action. Native clients can wake up on a screen change. */
    suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long): ScreenSnapshot {
        delay(millis)
        return observe()
    }
}
