package com.handfree.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.session.SessionStore
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs only on the disposable GitHub emulator; never grants permissions on a user's phone. */
@RunWith(AndroidJUnit4::class)
class AccessibilitySmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var automation: UiAutomation

    @Before fun connectService() {
        automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val info = automation.serviceInfo
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        shell("settings put secure enabled_accessibility_services com.handfree.app/com.handfree.app.accessibility.HandFreeAccessibilityService")
        shell("settings put secure accessibility_enabled 1")
        waitFor("Accessibility service did not connect") { HandFreeAccessibilityService.current != null }
        instrumentation.runOnMainSync { SessionStore.begin() }
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("Android Settings screen was not readable") {
            val snapshot = capture()
            snapshot.packageName == "com.android.settings" && snapshot.nodes.isNotEmpty()
        }
    }

    @After fun disconnectService() {
        instrumentation.runOnMainSync { SessionStore.finish() }
        if (::automation.isInitialized) {
            shell("settings put secure enabled_accessibility_services null")
            shell("settings put secure accessibility_enabled 0")
        }
    }

    @Test fun readsSettingsRejectsStaleTapAndNavigatesHome() = runBlocking {
        val snapshot = capture()
        assertEquals("com.android.settings", snapshot.packageName)
        assertTrue(snapshot.nodes.any { it.label.isNotBlank() })
        assertTrue(snapshot.availableApps.contains("com.android.settings"))

        val staleTap = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(
                DeviceAction("tap", "Test stale-screen rejection", nodeId = snapshot.nodes.first().id),
                snapshot.copy(packageName = "outdated.screen"),
            )
        }
        assertFalse(staleTap.success)
        assertTrue(staleTap.message.contains("Screen changed"))

        val home = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("home", "হোমে ফিরছি"), snapshot)
        }
        assertTrue(home.message, home.success)
        waitFor("Home navigation did not leave Android Settings") {
            capture().packageName.let { it != "com.android.settings" && it != "unavailable" }
        }
    }

    private fun capture(): ScreenSnapshot {
        val snapshot = AtomicReference<ScreenSnapshot>()
        instrumentation.runOnMainSync { snapshot.set(HandFreeAccessibilityService.current!!.capture()) }
        return snapshot.get()
    }

    private fun shell(command: String) {
        automation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        }
    }

    private fun waitFor(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(150)
        }
        fail(message)
    }
}
