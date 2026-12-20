package com.handfree.app.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityStateTest {
    private val packageName = "com.handfree.app"
    private val className = "com.handfree.app.accessibility.HandFreeAccessibilityService"

    @Test fun `a listed service counts even when stored in shorthand`() {
        assertTrue(AccessibilityState.isListed(true, "$packageName/.accessibility.HandFreeAccessibilityService", packageName, className))
        assertTrue(AccessibilityState.isListed(true, "com.other/.Service:$packageName/$className", packageName, className))
    }

    @Test fun `a different service or a disabled setting does not count`() {
        assertFalse(AccessibilityState.isListed(true, "com.other/.Service", packageName, className))
        assertFalse(AccessibilityState.isListed(true, "$packageName/.OtherService", packageName, className))
        assertFalse(AccessibilityState.isListed(false, "$packageName/.accessibility.HandFreeAccessibilityService", packageName, className))
        assertFalse(AccessibilityState.isListed(true, "", packageName, className))
        assertFalse(AccessibilityState.isListed(true, null, packageName, className))
    }

    @Test fun `the live connection is what makes the service ready`() {
        assertTrue(AccessibilityState.label(AccessibilityStatus.Connected).contains("চালু আছে"))
        assertTrue(AccessibilityState.label(AccessibilityStatus.EnabledNotConnected).contains("কাজ করছে না"))
        assertTrue(AccessibilityState.label(AccessibilityStatus.Disabled).contains("চালু করুন"))
    }
}
