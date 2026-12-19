package com.handfree.app.agent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.coroutines.delay

@Serializable
data class DeviceAction(
    val kind: String,
    val description: String,
    @SerialName("node_id") val nodeId: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    @SerialName("package_name") val packageName: String? = null,
    @SerialName("app_name") val appName: String? = null,
    @SerialName("start_x") val startX: Float? = null,
    @SerialName("start_y") val startY: Float? = null,
    @SerialName("end_x") val endX: Float? = null,
    @SerialName("end_y") val endY: Float? = null,
    val sensitive: Boolean = false,
    val x: Float? = null,
    val y: Float? = null,
) {
    fun validationError(): String? = when {
        description.isBlank() || description.length > 240 -> "Briefly describe the intended action (maximum 240 characters)."
        kind !in kinds -> "Unsupported action: $kind"
        kind in setOf("tap", "long_press", "type_text") && nodeId == null -> "A current node_id is required."
        nodeId != null && nodeId < 1 -> "Invalid node_id."
        kind == "type_text" && (text == null || text.length > 4000) -> "Text is required (maximum 4000 characters)."
        kind == "launch_app" && packageName.isNullOrBlank() && appName.isNullOrBlank() -> "package_name or app_name is required."
        kind == "scroll" && direction !in setOf("up", "down", "left", "right") -> "Invalid scroll direction."
        kind == "swipe" && listOf(startX, startY, endX, endY).any { it == null || !it.isFinite() || it !in 0.05f..0.95f } ->
            "Swipe coordinates must be between 0.05 and 0.95."
        kind == "tap_point" && listOf(x, y).any { it == null || !it.isFinite() || it !in 0.01f..0.99f } ->
            "Tap coordinates must be between 0.01 and 0.99."
        else -> null
    }

    companion object {
        val kinds = setOf("tap", "tap_point", "long_press", "type_text", "scroll", "swipe", "back", "home", "recents", "notifications", "launch_app", "wait")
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
)

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<ScreenNode>,
    val availableApps: String = "",
    val note: String = "",
    val width: Int = 0,
    val height: Int = 0,
) {
    // Recomputed immediately before an action to reject a changed screen.
    val token: String get() = (packageName + nodes.toString() + note + width + height).hashCode().toUInt().toString(16)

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

/** Optional provider capability for showing text as it arrives. */
interface StreamingAgentModel : AgentModel {
    suspend fun streamNext(
        messages: List<ChatMessage>,
        onText: (String) -> Unit,
        onToolCall: suspend (ToolCall) -> Boolean = { false },
    ): ChatMessage

    override suspend fun next(messages: List<ChatMessage>): ChatMessage = streamNext(messages, {}, { false })
}

interface DeviceController {
    suspend fun observe(): ScreenSnapshot
    suspend fun execute(action: DeviceAction, observed: ScreenSnapshot): ActionResult
    suspend fun screenshot(observed: ScreenSnapshot): ScreenImage = throw IllegalStateException("এই ডিভাইসে screenshot পাওয়া যাচ্ছে না।")

    /** Wait after a device action. Native clients can replace a blind sleep with an event. */
    suspend fun waitAfterAction(millis: Long) { delay(millis) }
}
