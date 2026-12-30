package com.handfree.app.accessibility

import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo

private val credentialHint = Regex(
    "(?i)(\\b(password|passcode|pass phrase|passphrase|pin|otp|one[ -]time (?:code|password)|verification code|security code)\\b|পাসওয়ার্ড|ওটিপি|পিন(?: কোড)?|যাচাইকরণ কোড)",
)
private val camelCase = Regex("([a-z])([A-Z])")

/** Keep the same credential classification for tree observations, actions, and images. */
internal fun AccessibilityNodeInfo.isCredentialField(): Boolean {
    if (isPassword) return true
    if (!isEditable) return false
    val metadata = "${viewIdResourceName.orEmpty().substringAfterLast('/')} ${hintText ?: ""} ${contentDescription ?: ""}"
    return protectedInput(inputType, metadata)
}

internal fun protectedInput(inputType: Int, metadata: String): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    val secureInput = when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        else -> false
    }
    return secureInput || credentialHint.containsMatchIn(camelCase.replace(metadata, "$1 $2").replace('_', ' '))
}
