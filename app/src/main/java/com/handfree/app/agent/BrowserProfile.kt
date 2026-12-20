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
            "com.android.chrome", "org.chromium", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.focus",
            "com.brave.browser", "com.microsoft.emmx", "com.sec.android.app.sbrowser",
            "com.opera.browser", "com.opera.mini.native", "com.duckduckgo.mobile.android",
            "com.google.android.webview",
        )

        fun find(packageName: String, label: String = ""): BrowserProfile {
            val packageMatch = known.any { packageName == it || packageName.startsWith("$it.") }
            val labelMatch = Regex("(?i)(chrome|firefox|brave|edge|samsung internet|opera|browser|duckduckgo)")
                .containsMatchIn(label)
            return if (packageMatch || (labelMatch && packageName.isNotBlank())) {
                BrowserProfile(isBrowser = true, maxNodes = 220, interactiveFirst = true)
            } else BrowserProfile()
        }
    }
}

fun ScreenSnapshot.isBrowserScreen(): Boolean = BrowserProfile.find(packageName, ActionPolicy.appLabel(this)).isBrowser
