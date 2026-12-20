package com.handfree.app.accessibility

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * What Android itself says about the service, independent of whether this
 * process happens to have it connected right now.
 *
 * After an update, reinstall, or an OEM killing the process, the enabled-service
 * setting can still list Hand Free while [HandFreeAccessibilityService.current]
 * is null: Settings then shows the switch on but "Not working". Keeping the two
 * facts separate lets the app tell the user to re-toggle the service instead of
 * claiming it is ready.
 */
enum class AccessibilityStatus {
    /** Not enabled in Android settings. */
    Disabled,
    /** Enabled in Android settings, but no live service instance is connected. */
    EnabledNotConnected,
    /** Enabled and connected in this process. */
    Connected,
}

object AccessibilityState {
    fun service(context: Context) = ComponentName(context, HandFreeAccessibilityService::class.java)

    /**
     * Parse Android's colon-separated enabled-service setting. A service can be
     * listed while its process is dead, which is exactly the "on but not working"
     * state, so this answers only whether Android intends to run it.
     *
     * Pure string parsing (no Android classes) so it can be unit tested. Entries
     * look like `com.handfree.app/.accessibility.HandFreeAccessibilityService` or
     * `com.handfree.app/com.handfree.app.accessibility.HandFreeAccessibilityService`.
     */
    fun isListed(enabled: Boolean, services: String?, packageName: String, className: String): Boolean {
        if (!enabled) return false
        for (entry in services.orEmpty().split(':')) {
            val slash = entry.indexOf('/')
            if (slash <= 0) continue
            val listedPackage = entry.substring(0, slash).trim()
            val listedClass = entry.substring(slash + 1).trim().let { if (it.startsWith('.')) listedPackage + it else it }
            if (listedPackage == packageName && listedClass.equals(className, ignoreCase = true)) return true
        }
        return false
    }

    /**
     * Opens Hand Free's own Accessibility detail page when the phone supports it,
     * so the user can re-toggle exactly this service. Falls back to the general list.
     */
    fun settingsIntent(context: Context): Intent {
        val component = service(context)
        // The details page accepts this action, but the constant is not part of
        // the public SDK (it failed to compile against SDK 35), so use its
        // documented value directly.
        val details = Intent(ACTION_ACCESSIBILITY_DETAILS)
            .putExtra(Intent.EXTRA_COMPONENT_NAME, component.flattenToString())
        val general = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        return if (details.resolveActivity(context.packageManager) != null) details
        // Some OEM settings apps ignore the component extra; the general list at
        // least always lands on the right screen.
        else general.putExtra(Intent.EXTRA_COMPONENT_NAME, component.flattenToString())
    }

    private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"

    fun isEnabledInSettings(context: Context): Boolean {
        val enabled = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val component = service(context)
        return isListed(enabled, services, component.packageName, component.className)
    }

    fun status(context: Context, connected: Boolean): AccessibilityStatus = when {
        connected -> AccessibilityStatus.Connected
        isEnabledInSettings(context) -> AccessibilityStatus.EnabledNotConnected
        else -> AccessibilityStatus.Disabled
    }

    /** The short line shown on the home screen for each state. */
    fun label(status: AccessibilityStatus): String = when (status) {
        AccessibilityStatus.Connected -> "Accessibility চালু আছে"
        AccessibilityStatus.EnabledNotConnected ->
            "Accessibility চালু দেখাচ্ছে, কিন্তু কাজ করছে না। ট্যাপ করে এটি বন্ধ করে আবার চালু করুন"
        AccessibilityStatus.Disabled -> "Accessibility চালু করুন"
    }
}
