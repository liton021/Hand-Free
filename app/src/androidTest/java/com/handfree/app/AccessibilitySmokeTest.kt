package com.handfree.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.BitmapFactory
import android.graphics.Color
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.session.SessionStore
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionControl
import java.util.concurrent.atomic.AtomicReference
import java.io.File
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
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("settings put secure enabled_accessibility_services com.handfree.app/com.handfree.app.accessibility.HandFreeAccessibilityService")
        shell("settings put secure accessibility_enabled 1")
        waitFor("Accessibility service did not connect") { HandFreeAccessibilityService.current != null }
        instrumentation.runOnMainSync { SessionStore.begin() }
    }

    @After fun disconnectService() {
        instrumentation.runOnMainSync { SessionStore.finish() }
        if (::automation.isInitialized) {
            shell("settings put secure enabled_accessibility_services null")
            shell("settings put secure accessibility_enabled 0")
        }
    }

    @Test fun readsSettingsRejectsStaleTapAndNavigatesHome() = runBlocking {
        context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val snapshot = waitForSnapshot("Android Display Settings was not readable") {
            it.packageName == "com.android.settings" && it.nodes.isNotEmpty()
        }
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
        assertTrue(staleTap.message, staleTap.message.contains("foreground app changed"))

        val home = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("home", "হোমে ফিরছি"), snapshot)
        }
        assertTrue(home.message, home.success)
        waitFor("Home navigation did not leave Android Settings") {
            capture().packageName.let { it != "com.android.settings" && it != "unavailable" }
        }
    }

    @Test fun floatingAssistantWorksWhileAnotherAppIsInFront() {
        openFixture()
        instrumentation.runOnMainSync { SessionStore.speaking("অন্য অ্যাপের ওপর থেকেও কথা বলতে পারি।") }
        waitFor("Floating assistant icon was not visible") { findOverlay("Hand Free ভাসমান আইকন", byDescription = true) }
        assertTrue(findOverlay("Hand Free ভাসমান আইকন", byDescription = true, click = true))
        waitFor("Floating panel did not open") { findOverlay("আবার শুনুন") }
        assertTrue(findOverlay("বিরতি", click = true))
        assertEquals(SessionControl.Pause, SessionStore.controls.tryReceive().getOrNull())
        assertTrue(findOverlay("আবার শুনুন", click = true))
        assertEquals(SessionControl.Listen, SessionStore.controls.tryReceive().getOrNull())
        instrumentation.runOnMainSync { SessionStore.phase(SessionPhase.Paused) }
        automation.takeScreenshot().let { bitmap ->
            val directory = File("/sdcard/Download/hand-free-screenshots")
            // Shared external app storage lets the emulator shell preserve the screenshot.
            val image = File(context.getExternalFilesDir("screenshots")!!.apply { mkdirs() }, "floating-assistant.png")
            image.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            shell("mkdir -p ${directory.absolutePath}")
            shell("cp ${image.absolutePath} ${directory.absolutePath}/floating-assistant.png")
        }
    }

    @Test fun screenshotsMaskPasswordFieldsBeforeLeavingTheDevice() = runBlocking {
        openFixture()
        val snapshot = waitForSnapshot("Test password field did not appear") { it.nodes.any { node -> node.password } }
        assertFalse(snapshot.describe().contains("MASK_THIS_PASSWORD"))
        val password = snapshot.nodes.first { it.password }
        val image = withContext(Dispatchers.Main) { HandFreeAccessibilityService.current!!.captureImage(snapshot) }
        val bytes = Base64.decode(image.base64, Base64.NO_WRAP)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            val x = ((password.bounds.left + password.bounds.right) / 2f * bitmap.width / snapshot.width).toInt()
            val y = ((password.bounds.top + password.bounds.bottom) / 2f * bitmap.height / snapshot.height).toInt()
            assertEquals(Color.BLACK, bitmap.getPixel(x, y))
        } finally { bitmap.recycle() }
    }

    @Test fun scrollFallsBackWhenNoScrollableNodeAndPressEnterSubmitsSearch() = runBlocking {
        val fixture = openFixture()
        assertFalse("Fixture must exercise gestures rather than semantic scrolling", fixture.nodes.any { it.scrollable })
        val list = fixture.nodes.first { it.label == "Gesture-only list" }
        val scrolled = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("scroll", "নিচে স্ক্রল", nodeId = list.id, direction = "down"), fixture)
        }
        assertTrue(scrolled.message, scrolled.success)
        waitFor("The swipe did not move the list") { ScreenFixtureActivity.scrollOffset > 0 }

        val searchScreen = capture()
        val search = searchScreen.nodes.first { it.editable && !it.password && it.label.contains("Search fixture") }
        val typed = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("type_text", "লিখছি", search.id, text = "hello"), searchScreen)
        }
        assertTrue(typed.message, typed.success)
        val beforeEnter = waitForSnapshot("Search text was not set") { it.nodes.any { node -> node.editable && node.label.contains("hello") } }
        val typedSearch = beforeEnter.nodes.first { it.editable && it.label.contains("hello") }
        val entered = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("press_enter", "সার্চ জমা", typedSearch.id), beforeEnter)
        }
        assertTrue(entered.message, entered.success)
        waitFor("Search editor action was not delivered") { ScreenFixtureActivity.lastEditorAction == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH }

        val beforePassword = capture()
        val password = beforePassword.nodes.first { it.password }
        val blocked = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("press_enter", "পাসওয়ার্ড জমা", password.id), beforePassword)
        }
        assertFalse(blocked.success)
    }

    private fun findOverlay(text: String, byDescription: Boolean = false, click: Boolean = false): Boolean {
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo): Boolean {
            val label = if (byDescription) node.contentDescription?.toString().orEmpty() else node.text?.toString().orEmpty()
            if (label.startsWith(text)) return if (click) node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) else true
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                try { if (walk(child)) return true } finally { @Suppress("DEPRECATION") child.recycle() }
            }
            return false
        }
        automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.forEach { window ->
            val root = window.root ?: return@forEach
            try { if (walk(root)) return true } finally { @Suppress("DEPRECATION") root.recycle() }
        }
        return false
    }

    private fun capture(): ScreenSnapshot {
        val snapshot = AtomicReference<ScreenSnapshot>()
        instrumentation.runOnMainSync { snapshot.set(HandFreeAccessibilityService.current!!.capture()) }
        return snapshot.get()
    }

    private fun openFixture(): ScreenSnapshot {
        val testContext = instrumentation.context
        testContext.startActivity(Intent().setClassName(testContext.packageName, ScreenFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        return waitForSnapshot("Fixture did not come to the foreground") {
            it.packageName == testContext.packageName && it.nodes.any { node -> node.label == "Gesture-only list" }
        }
    }

    private fun waitForSnapshot(message: String, condition: (ScreenSnapshot) -> Boolean): ScreenSnapshot {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        var snapshot = capture()
        while (!condition(snapshot) && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(150)
            snapshot = capture()
        }
        assertTrue("$message: ${snapshot.packageName}; ${snapshot.note}; ${snapshot.nodes.take(3).map { it.label }}", condition(snapshot))
        return snapshot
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
