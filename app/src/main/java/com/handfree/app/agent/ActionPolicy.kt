package com.handfree.app.agent

enum class ActionDecision { Allow, Confirm, Block }

object ActionPolicy {
    private val sensitive = Regex(
        "(?i)(\\b(send|pay|purchase|buy|delete|remove|uninstall|transfer|post|publish|call|order|subscribe|confirm payment)\\b|পাঠা|পাঠান|মুছ|ডিলিট|কিনুন|পেমেন্ট|কল করুন|প্রকাশ|ট্রান্সফার)",
    )

    fun decide(action: DeviceAction, screen: ScreenSnapshot): ActionDecision {
        val node = screen.nodes.firstOrNull { it.id == action.nodeId }
        if (node?.password == true) return ActionDecision.Block
        val systemConsent = screen.packageName.contains("permissioncontroller") ||
            screen.packageName.contains("packageinstaller")
        if (systemConsent && action.kind !in setOf("back", "home", "wait")) return ActionDecision.Block
        if (action.kind == "tap_point") return ActionDecision.Confirm
        if (action.sensitive) return ActionDecision.Confirm
        if (action.kind in setOf("tap", "long_press")) {
            // Text labels often delegate their click to a surrounding button or row.
            val clickTarget = screen.nodes.filter {
                node != null && it.clickable && it.path.size < node.path.size && node.path.take(it.path.size) == it.path
            }.maxByOrNull { it.path.size }?.takeUnless { node?.clickable == true } ?: node
            val labels = screen.nodes.filter {
                it.id == clickTarget?.id || (clickTarget != null && it.path.size > clickTarget.path.size && it.path.take(clickTarget.path.size) == clickTarget.path)
            }.joinToString(" ") { it.label + " " + it.viewId.substringAfterLast('/') }
            if (sensitive.containsMatchIn(labels.replace('_', ' '))) return ActionDecision.Confirm
        }
        return ActionDecision.Allow
    }
}

object VoiceCommands {
    private fun normalize(text: String) = text.lowercase().trim().trim('.', '!', '?', '।', ' ', '၊')
    fun isStop(text: String) = normalize(text) in setOf(
        "stop", "stop now", "stop session", "cancel session", "থামো", "থামুন", "থামাও", "বন্ধ করো", "সেশন বন্ধ করো",
    )
    fun isPause(text: String) = normalize(text) in setOf("pause", "pause session", "বিরতি", "একটু থামো", "অপেক্ষা করো")
    fun approval(text: String): Boolean? = when (normalize(text)) {
        "yes", "yes confirm", "confirm", "do it", "হ্যাঁ", "হ্যা", "হ্যাঁ করো", "করো", "নিশ্চিত", "নিশ্চিত করছি" -> true
        "no", "cancel", "don't", "না", "করো না", "বাতিল", "বাতিল করো" -> false
        else -> if (isStop(text)) false else null
    }
}
