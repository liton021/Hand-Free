package com.handfree.app.agent

/**
 * Browser-aware observation limits. Browser web content is virtualized and can have far more
 * nodes than a native app, so browsers get a larger budget and interactive nodes are kept first.
 */
data class BrowserProfile(
    val isBrowser: Boolean = false,
    val maxNodes: Int = 120,
    val interactiveFirst: Boolean = false,
) {
    companion object {
        private val known = listOf(
            "com.android.chrome", "org.chromium.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus",
            "com.brave.browser", "com.microsoft.emmx", "com.sec.android.app.sbrowser",
            "com.opera.browser", "com.opera.mini.native", "com.duckduckgo.mobile.android",
        )
        private val browserLabel = Regex("(?i)^(chrome|chromium|firefox|brave|microsoft edge|edge|samsung internet|opera|duckduckgo|browser)( .*)?$")
        private val addressIds = setOf(
            "url_bar", "url_field", "location_bar_edit_text", "mozac_browser_toolbar_url_view",
            "mozac_browser_toolbar_edit_url_view", "omnibarTextInput", "omnibarTextInputEditText",
        )

        fun find(packageName: String, label: String = ""): BrowserProfile {
            val packageMatch = known.any { packageName == it || packageName.startsWith("$it.") }
            val labelMatch = browserLabel.matches(label.trim())
            return if (packageMatch || (labelMatch && packageName.isNotBlank())) {
                BrowserProfile(isBrowser = true, maxNodes = 220, interactiveFirst = true)
            } else BrowserProfile()
        }

        fun isAddressBar(packageName: String, node: ScreenNode): Boolean =
            packageName in known && node.viewId.startsWith("$packageName:id/") &&
                node.viewId.substringAfterLast('/') in addressIds
    }
}

fun ScreenSnapshot.isBrowserScreen(): Boolean = BrowserProfile.find(packageName, ActionPolicy.appLabel(this)).isBrowser
