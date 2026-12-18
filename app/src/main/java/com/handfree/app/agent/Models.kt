package com.handfree.app.agent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
) {
    fun validationError(): String? = when {
        description.isBlank() || description.length > 240 -> "Briefly describe the intended action (maximum 240 characters)."
        kind !in kinds -> "Unsupported action: $kind"
        kind in setOf("tap", "long_press", "type_text") && nodeId == null -> "A current node_id is required."
        nodeId != null && nodeId < 1 -> "Invalid node_id."
        kind == "type_text" && (text == null || text.length > 4000) -> "Text is required (maximum 4000 characters)."
        kind == "launch_app" && packageName.isNullOrBlank() -> "package_name is required."
        kind == "scroll" && direction !in setOf("up", "down", "left", "right") -> "Invalid scroll direction."
        kind == "swipe" && listOf(startX, startY, endX, endY).any { it == null || !it.isFinite() || it !in 0.05f..0.95f } ->
            "Swipe coordinates must be between 0.05 and 0.95."
        else -> null
    }

    companion object {
        val kinds = setOf("tap", "long_press", "type_text", "scroll", "swipe", "back", "home", "recents", "notifications", "launch_app", "wait")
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
) {
    // Recomputed immediately before an action to reject a changed screen.
    val token: String get() = (packageName + nodes.toString() + note).hashCode().toUInt().toString(16)

    fun describe(): String = buildString {
        appendLine("Screen: $token; app: $packageName")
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
)

@Serializable
data class ToolCall(val id: String, val type: String = "function", val function: ToolFunction)

@Serializable
data class ToolFunction(val name: String, val arguments: String)

data class ActionResult(val success: Boolean, val message: String)

fun interface AgentModel {
    suspend fun next(messages: List<ChatMessage>): ChatMessage
}

interface DeviceController {
    suspend fun observe(): ScreenSnapshot
    suspend fun execute(action: DeviceAction, observed: ScreenSnapshot): ActionResult
}
