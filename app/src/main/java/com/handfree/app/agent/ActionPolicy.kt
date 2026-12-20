package com.handfree.app.agent

enum class ActionDecision { Allow, Confirm, Block }

/**
 * How much user involvement an action needs.
 * Auto: run silently. Notify: run, but show what happened. Confirm: ask first, one time.
 * UserOnly: never perform; point the user at it instead.
 */
enum class ActionRisk { Auto, Notify, Confirm, UserOnly }

data class PolicyDecision(
    val risk: ActionRisk,
    val summary: String,
    val reason: String = "",
) {
    val decision: ActionDecision
        get() = when (risk) {
            ActionRisk.Auto, ActionRisk.Notify -> ActionDecision.Allow
            ActionRisk.Confirm -> ActionDecision.Confirm
            ActionRisk.UserOnly -> ActionDecision.Block
        }
}

object ActionPolicy {
    private val sensitive = Regex(
        "(?i)(\\b(send|pay|purchase|buy|delete|remove|uninstall|transfer|post|publish|call|order|subscribe|confirm payment)\\b|পাঠা|পাঠান|মুছ|ডিলিট|কিনুন|পেমেন্ট|কল করুন|প্রকাশ|ট্রান্সফার)",
    )

    /** Apps where a stray tap or typed text can move money or expose credentials. */
    private val guardedApps = Regex(
        "(?i)(bank|wallet|bkash|nagad|upay|paypal|stripe|paisa|authenticator|password|keepass|bitwarden|1password)",
    )

    fun assess(action: DeviceAction, screen: ScreenSnapshot): PolicyDecision {
        val node = screen.nodes.firstOrNull { it.id == action.nodeId }
        val summary = summarize(action, screen, node)
        if (node?.password == true) {
            return PolicyDecision(ActionRisk.UserOnly, summary, "Password fields must be handled by the user.")
        }
        val systemConsent = screen.packageName.contains("permissioncontroller") ||
            screen.packageName.contains("packageinstaller")
        if (systemConsent && action.kind !in setOf("back", "home", "wait")) {
            return PolicyDecision(ActionRisk.UserOnly, summary, "Android consent must be granted by the user.")
        }
        if (action.kind == "tap_point") return PolicyDecision(ActionRisk.Confirm, summary)
        if (action.kind == "open_url") return PolicyDecision(ActionRisk.Notify, summary)
        if (action.kind == "press_enter") {
            return PolicyDecision(if (guardedApps.containsMatchIn(screen.packageName)) ActionRisk.Confirm else ActionRisk.Notify, summary)
        }
        if (action.sensitive) return PolicyDecision(ActionRisk.Confirm, summary)
        if (action.kind in setOf("tap", "long_press")) {
            // Text labels often delegate their click to a surrounding button or row.
            val clickTarget = screen.nodes.filter {
                node != null && it.clickable && it.path.size < node.path.size && node.path.take(it.path.size) == it.path
            }.maxByOrNull { it.path.size }?.takeUnless { node?.clickable == true } ?: node
            val labels = screen.nodes.filter {
                it.id == clickTarget?.id || (clickTarget != null && it.path.size > clickTarget.path.size && it.path.take(clickTarget.path.size) == clickTarget.path)
            }.joinToString(" ") { it.label + " " + it.viewId.substringAfterLast('/') }
            if (sensitive.containsMatchIn(labels.replace('_', ' '))) return PolicyDecision(ActionRisk.Confirm, summary)
        }
        if (guardedApps.containsMatchIn(screen.packageName) && action.kind in setOf("tap", "long_press", "type_text")) {
            return PolicyDecision(ActionRisk.Confirm, summary)
        }
        return PolicyDecision(ActionRisk.Auto, summary)
    }

    fun decide(action: DeviceAction, screen: ScreenSnapshot): ActionDecision = assess(action, screen).decision

    /** One-line, action-bound text for the confirmation panel. */
    fun summarize(
        action: DeviceAction,
        screen: ScreenSnapshot,
        node: ScreenNode? = screen.nodes.firstOrNull { it.id == action.nodeId },
        includeText: Boolean = false,
    ): String = buildString {
        val app = appLabel(screen)
        if (app.isNotBlank()) append("$app: ")
        append(action.description)
        if (node != null && !node.password && node.label.isNotBlank()) append(" · ${node.label.take(60)}")
        if (includeText) {
            action.text?.takeIf { it.isNotBlank() }?.let { append(" · লেখা: “${it.take(80)}”") }
            action.url?.let { append(" · ${it.take(120)}") }
        }
    }.take(400)

    fun appLabel(screen: ScreenSnapshot): String = screen.availableApps.lineSequence()
        .firstOrNull { it.substringAfterLast('=') == screen.packageName }
        ?.substringBeforeLast('=')?.trim().orEmpty()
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
