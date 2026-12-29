package com.handfree.app.data

import com.handfree.app.agent.*
import kotlinx.serialization.Serializable

private val privateData = Regex("(?i)(password|passcode|\\bpin\\b|otp|secret|api[ _-]?key|token|bearer|পাসওয়ার্ড|পাসওয়ার্ড|ওটিপি|পিন কোড|https?://|@|[0-9০-৯]{4,}|[A-Za-z0-9_-]{24,})")
fun safeNote(text: String, limit: Int) = text.isNotBlank() && text.length <= limit &&
    text.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } && !privateData.containsMatchIn(text)

@Serializable
data class LearnedTap(val label: String, val role: String, val resource: String, val expected: String = "", val variable: Boolean = false) {
    fun matches(node: ScreenNode) = node.enabled && node.clickable && !node.password && !node.editable &&
        node.role == role && node.viewId == resource && node.label == label && node.bounds.area > 0

    fun verified(screen: ScreenSnapshot) = expected.isNotBlank() && screen.nodes.any { !it.password && !it.editable && it.label == expected }
}

@Serializable
data class LearnedPath(val app: String, val version: Long, val language: String, val steps: List<LearnedTap>) {
    fun next(screen: ScreenSnapshot, installed: Long, locale: String, index: Int, option: String = ""): DeviceAction? {
        if (screen.packageName != app || installed != version || language != locale || !allowed(screen)) return null
        val step = steps.getOrNull(index) ?: return null
        if (index > 0 && !steps[index - 1].verified(screen)) return null
        if (option.isNotEmpty() && (!step.variable || !safeNote(option, 64))) return null
        val chosen = if (option.isEmpty()) step else step.copy(label = option)
        val node = screen.observedNodes.singleOrNull(chosen::matches) ?: return null
        if (node !in screen.nodes || node.bounds.left >= screen.width || node.bounds.top >= screen.height ||
            node.bounds.right <= 0 || node.bounds.bottom <= 0) return null
        val action = DeviceAction("tap", "শেখানো ধাপ ${index + 1}: ${chosen.label}", node.id)
        return action.takeIf { ActionPolicy.assess(it, screen).risk == ActionRisk.Auto }?.copy(sensitive = step.variable || index == 0)
    }

    companion object {
        fun allowed(screen: ScreenSnapshot) = screen.treeComplete && !screen.protectedWindow &&
            screen.packageName !in setOf("com.handfree.app", "", "locked", "unavailable") &&
            !screen.isBrowserScreen() && ActionPolicy.allowsSwipe(screen) && screen.observedNodes.none { it.password }
    }
}

@Serializable
data class PersonalLibrary(
    val notes: Map<String, String> = emptyMap(),
    val paths: Map<String, LearnedPath> = emptyMap(),
    val workspace: Map<String, FileReference> = emptyMap(),
    val writes: Map<String, WriteReceipt> = emptyMap(),
    val mediaUri: String = "",
    val mediaName: String = "",
) {
    fun remember(name: String, value: String): PersonalLibrary {
        require(safeNote(name, 48) && safeNote(value, 240) && (notes.size < 50 || name in notes))
        return copy(notes = notes + (name to value))
    }

    fun teach(name: String, path: LearnedPath): PersonalLibrary {
        require(safeNote(name, 48) && path.steps.size in 1..16 && (paths.size < 20 || name in paths))
        require(path.app.isNotBlank() && path.version >= 0 && path.language.isNotBlank())
        require(path.steps.all { safeNote(it.label, 64) && safeNote(it.expected, 64) && it.resource.length <= 160 && it.role.length <= 120 })
        return copy(paths = paths + (name to path))
    }

    fun forgetPath(name: String): PersonalLibrary = copy(paths = paths - name)

    fun selectMedia(uri: String, name: String): PersonalLibrary {
        require(uri.startsWith("content://") && uri.length <= 600 && name.isNotBlank() && name.length <= 160 && name.none { it.isISOControl() })
        return copy(mediaUri = uri, mediaName = name)
    }
}

@Serializable
data class FileReference(val kind: String, val title: String, val owner: String, val contentCheck: String = "")

@Serializable
data class WriteReceipt(val operation: String, val target: String, val result: String? = null)
