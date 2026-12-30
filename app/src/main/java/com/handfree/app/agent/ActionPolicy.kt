package com.handfree.app.agent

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
)

object ActionPolicy {
    const val GOOGLE_DOCS = "com.google.android.apps.docs.editors.docs"
    private val sensitive = Regex(
        "(?i)(\\b(send|submit|dial|call|post|publish|delete|remove|uninstall|order|subscribe|bookmark|sign out|log out|change account|turn off|turn on|overwrite|replace|share|allow)\\b|পাঠা|জমা দিন|মুছ|ডিলিট|কল করুন|ফোন করুন|প্রকাশ|পোস্ট করুন|প্রতিস্থাপন|ওভাররাইট|শেয়ার|শেয়ার)",
    )
    private val payment = Regex(
        "(?i)(\\b(pay|purchase|buy|place order|send money|transfer|cash out|slide to pay)\\b|পেমেন্ট|টাকা পাঠা|টাকা দিন|কিনুন|পরিশোধ|ট্রান্সফার|ক্যাশ আউট)",
    )
    private val restrictedSetting = Regex(
        "(?i)(device admin|device owner|factory reset|erase all data|install unknown apps|allow from this source|restricted settings|app permissions|permission manager|hand free|handfree|ডিভাইস অ্যাডমিন|ফ্যাক্টরি রিসেট|সব ডেটা মুছ|অজানা অ্যাপ|অ্যাপের অনুমতি)",
    )
    private val install = Regex("(?i)\\b(install|installing|reinstall)\\b|ইনস্টল")
    private val ambiguousCommit = Regex("(?i)\\b(confirm|continue|ok|submit|done|approve|authorize|next|send|finish)\\b|এগিয়ে যান|নিশ্চিত|পরবর্তী|পাঠান")
    private val financeApps = Regex("(?i)(bank|wallet|bkash|nagad|upay|paypal|stripe|paisa|rocket)")
    private val credentialsApps = Regex("(?i)(authenticator|password|keepass|bitwarden|1password)")
    private val communicationApps = Regex("(?i)(messag|dialer|telecom|whatsapp|telegram|signal|viber|linecorp|skype|discord|snapchat)")
    private val camelCase = Regex("([a-z])([A-Z])")

    fun isSystemConsent(packageName: String): Boolean = packageName == "android" ||
        packageName.contains("permissioncontroller", ignoreCase = true) || packageName.contains("packageinstaller", ignoreCase = true)

    fun isCredentialApp(packageName: String): Boolean = credentialsApps.containsMatchIn(packageName)

    fun allowsSwipe(screen: ScreenSnapshot): Boolean = !screen.protectedWindow && !isSystemConsent(screen.packageName) &&
        !isCredentialApp(screen.packageName) && !financeApps.containsMatchIn(screen.packageName) &&
        !isRestrictedSettingsScreen(screen) && screen.packageName !in setOf("com.android.systemui", "com.android.vending", "com.sec.android.app.samsungapps")

    private fun isRestrictedSettingsScreen(screen: ScreenSnapshot) = screen.packageName == "com.android.settings" &&
        screen.observedNodes.any { restrictedSetting.containsMatchIn(it.policyLabels()) }

    fun clickTarget(action: DeviceAction, screen: ScreenSnapshot, node: ScreenNode): ScreenNode {
        fun handlesClick(candidate: ScreenNode) = if (action.kind == "tap") candidate.clickable else candidate.longClickable
        return if (handlesClick(node)) node else screen.observedNodes.filter {
            handlesClick(it) && node.isDescendantOf(it)
        }.maxByOrNull { it.path.size } ?: node
    }

    fun assess(action: DeviceAction, screen: ScreenSnapshot): PolicyDecision {
        val node = screen.observedNodes.firstOrNull { it.id == action.nodeId }
        fun confirm(target: ScreenNode? = node) = PolicyDecision(ActionRisk.Confirm, summarize(action, screen, target, includeText = true))
        fun manual(reason: String) = PolicyDecision(ActionRisk.UserOnly, "", reason)
        if (screen.packageName == "locked") return manual("The user must unlock the device.")
        if ((screen.protectedWindow || isSystemConsent(screen.packageName) || isCredentialApp(screen.packageName)) &&
            action.kind !in setOf("back", "home", "wait")) {
            return manual("Android consent, installation and credential screens must be handled by the user.")
        }
        if (screen.packageName == "com.handfree.app" && action.usesScreen) return manual("Hand Free settings must be handled by the user.")
        if (node?.password == true) {
            return manual("Passwords, PINs and one-time codes must be handled by the user.")
        }
        val finance = financeApps.containsMatchIn(screen.packageName)
        val communication = communicationApps.containsMatchIn(screen.packageName)
        val systemSettings = screen.packageName == "com.android.settings"
        val systemUi = screen.packageName == "com.android.systemui"
        val appStore = screen.packageName in setOf("com.android.vending", "com.sec.android.app.samsungapps")
        if (isRestrictedSettingsScreen(screen) && action.usesScreen && action.kind != "scroll") {
            return manual("Installation, device administration, reset and Hand Free access changes are user-only.")
        }
        if (action.kind == "insert_text") {
            if (action.validationError() != null || !screen.treeComplete || !allowsSwipe(screen) || screen.isBrowserScreen() ||
                communication || systemSettings || screen.packageName in setOf("", "unavailable", "com.google.android.gm") ||
                screen.observedNodes.any { it.password || (it.clickable && payment.containsMatchIn(it.policyLabels())) }) {
                return manual("Document insertion is unavailable on this screen. Never substitute Enter, paste or a form submission.")
            }
            if (action.nodeId == null) {
                if (screen.packageName != GOOGLE_DOCS || screen.docsEditor == null) return manual("No verified Google Docs cursor. Enter edit mode and place the cursor, then get_screen again.")
            } else if (node == null || !node.enabled || !node.focused || !node.editable || !node.multiline ||
                node.selectionStart < 0 || node.selectionStart != node.selectionEnd ||
                screen.observedNodes.count { it.editable && it.focused } != 1) {
                return manual("Place a single cursor in a multiline document field without selecting text, then call get_screen.")
            }
            return confirm()
        }
        if (action.kind == "type_text" && (node?.multiline == true || screen.packageName == GOOGLE_DOCS)) {
            if (screen.docsEditor != null || (node?.multiline == true && !communication && !screen.isBrowserScreen() && screen.packageName != "com.google.android.gm"))
                return manual("Do not replace the document. Call get_screen then insert_text at its focused cursor.")
            return confirm()
        }
        if (action.kind == "swipe" && !allowsSwipe(screen)) {
            return manual("Use semantic scrolling or have the user swipe here.")
        }
        if (action.kind in setOf("set_progress", "drag", "zoom_in", "zoom_out")) {
            if (node == null || node.editable || !node.enabled || !screen.treeComplete || !allowsSwipe(screen) ||
                screen.observedNodes.any { it.password || payment.containsMatchIn(it.policyLabels()) } ||
                (action.kind == "set_progress" && node.slider == null) ||
                (action.kind == "drag" && !node.bounds.encloses(action, screen))) {
                return manual("This target does not support a verified adjustment.")
            }
            return confirm()
        }
        if (action.kind == "press_enter") {
            if (!action.sensitive && node != null && BrowserProfile.isAddressBar(screen.packageName, node)) {
                return PolicyDecision(ActionRisk.Notify, summarize(action, screen, node))
            }
            if (finance || communication || screen.observedNodes.any { it.clickable && payment.containsMatchIn(it.policyLabels()) }) {
                return manual("Use the visible send or call control for approval, or submit the payment yourself.")
            }
            return confirm()
        }

        if (action.kind in setOf("tap", "long_press", "tap_point")) {
            val point = action.kind == "tap_point"
            val target = node?.let { clickTarget(action, screen, it) }
            val related = if (point) {
                val x = (action.x ?: -1f) * screen.width
                val y = (action.y ?: -1f) * screen.height
                screen.observedNodes.filter { it.bounds.contains(x, y) }
            } else if (target == null) emptyList() else screen.observedNodes.filter { it.id == target.id || it.isDescendantOf(target) }
            if (related.any { it.password }) return manual("A credential field is protected.")
            val intent = related.joinToString(" ") { it.policyLabels() } + " ${action.description}"
            val checkout = finance || screen.observedNodes.any { it.clickable && payment.containsMatchIn(it.policyLabels()) }
            if (target?.editable != true && (payment.containsMatchIn(intent) || (checkout &&
                    (point || related.none { it.label.isNotBlank() } || ambiguousCommit.containsMatchIn(intent))))) {
                return manual("You must take the final payment or money-transfer step yourself.")
            }
            if ((systemSettings && restrictedSetting.containsMatchIn(intent)) ||
                (point && (systemSettings || systemUi || appStore)) || (appStore && install.containsMatchIn(intent))) {
                return manual("Installation, device administration, reset and Hand Free access changes are user-only.")
            }
            if (sensitive.containsMatchIn(intent) || point || finance || (communication && target?.editable != true)) {
                return confirm(target?.takeIf { it.label.isNotBlank() } ?: node ?: related.minByOrNull { it.bounds.area })
            }
        }
        if (action.sensitive || (finance && action.kind == "type_text")) return confirm()
        if (action.kind in setOf("launch_app", "open_url") || (node != null && screen.isBrowserScreen() &&
                (node.viewId.endsWith("/tab_switcher_button") || node.viewId.endsWith("/tabs_button")) && action.kind == "tap")) {
            return PolicyDecision(ActionRisk.Notify, summarize(action, screen, node, includeText = action.kind == "open_url"))
        }
        return PolicyDecision(ActionRisk.Auto, action.description)
    }

    private fun ScreenNode.isDescendantOf(parent: ScreenNode): Boolean =
        path.size > parent.path.size && path.take(parent.path.size) == parent.path

    private fun ScreenNode.policyLabels(): String =
        "$label ${camelCase.replace(viewId.substringAfterLast('/'), "$1 $2").replace('_', ' ')} $actionLabel"

    /** Show screen-derived details as well as the model's description. */
    fun summarize(
        action: DeviceAction,
        screen: ScreenSnapshot,
        node: ScreenNode? = screen.nodes.firstOrNull { it.id == action.nodeId },
        includeText: Boolean = false,
    ): String = buildString {
        val app = if (action.kind == "launch_app") appLabel(screen, action.packageName.orEmpty()) else appLabel(screen)
        appendLine("অ্যাপ: $app")
        val target = node?.takeUnless { it.password }?.label?.takeIf { it.isNotBlank() }
        if (target != null) appendLine("স্ক্রিনে: ${target.take(100)}")
        if (action.kind == "tap_point") appendLine("স্ক্রিনে ট্যাপ: (${action.x}, ${action.y})")
        if (action.kind == "set_progress") appendLine("স্লাইডার: ${node?.slider?.percentage}% → ${action.percent}%")
        if (action.kind == "drag") appendLine("টানুন: (${action.startX}, ${action.startY}) → (${action.endX}, ${action.endY})")
        if (action.kind.startsWith("zoom_")) appendLine(if (action.kind == "zoom_in") "বড় করুন" else "ছোট করুন")
        if (includeText) {
            if (action.kind == "type_text") appendLine("লেখা: “${action.text.orEmpty()}”")
            if (action.kind == "insert_text") appendLine("কার্সরের জায়গায় এই লেখা যোগ করব:\n“${action.text.orEmpty()}”")
            if (action.kind == "open_url") appendLine("লিংক: ${action.url.orEmpty()}")
        }
        append(action.description)
    }

    fun appLabel(screen: ScreenSnapshot, packageName: String = screen.packageName): String = screen.availableApps.lineSequence()
        .firstOrNull { it.substringAfterLast('=') == packageName }
        ?.substringBeforeLast('=')?.trim() ?: packageName
}

object VoiceCommands {
    private fun normalize(text: String) = text.lowercase().trim().trim('.', '!', '?', '।', ' ', '၊')
    private fun words(text: String) = normalize(text).split(Regex("[\\s,]+")).filter { it.isNotBlank() }
    // Only clear answers count. Negations stay in the no set so "ঠিক নয়" is
    // never read as consent from the word "ঠিক".
    private val yesWords = setOf("yes", "yeah", "yep", "sure", "ok", "okay", "confirm", "হ্যাঁ", "হ্যা", "হা")
    private val noWords = setOf("no", "nope", "not", "never", "cancel", "stop", "না", "নাহ", "নয়", "বাতিল", "থামো", "থামুন")
    fun isStop(text: String) = normalize(text) in setOf(
        "stop", "stop now", "stop session", "cancel session", "থামো", "থামুন", "থামাও", "বন্ধ করো", "সেশন বন্ধ করো",
    )
    fun isPause(text: String) = normalize(text) in setOf("pause", "pause session", "বিরতি", "একটু থামো", "অপেক্ষা করো")
    fun isCancelTask(text: String) = normalize(text) in setOf(
        "দাঁড়াও", "দাঁড়াও", "দাঁড়ান", "দাঁড়ান", "বাদ দাও", "এই কাজটা বাদ দাও", "কাজটা বাতিল করো",
        "cancel", "cancel task", "stop task", "never mind", "nevermind",
    )

    /**
     * Speech recognizers rarely return exactly "হ্যাঁ": they add particles,
     * punctuation, or a trailing clause. A short phrase that clearly contains a
     * yes or no is accepted; a longer sentence, or one containing both, stays
     * unanswered so the user is asked again instead of a stray word granting
     * permission.
     */
    fun approval(text: String): Boolean? {
        if (isStop(text)) return false
        val tokens = words(text)
        if (tokens.isEmpty() || tokens.size > 4) return null
        val yes = tokens.any { it in yesWords }
        val no = tokens.any { it in noWords }
        return when {
            yes && !no -> true
            no && !yes -> false
            else -> null
        }
    }
}
