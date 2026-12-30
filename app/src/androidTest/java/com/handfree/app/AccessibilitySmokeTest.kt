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
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.accessibility.AccessibilityDevice
import com.handfree.app.accessibility.Demonstration
import com.handfree.app.accessibility.versionOf
import com.handfree.app.agent.TargetGrid
import com.handfree.app.agent.LiveRoute
import com.handfree.app.agent.ProviderException
import com.handfree.app.agent.GOOGLE_LIVE
import com.handfree.app.data.SettingsStore
import kotlinx.serialization.json.*
import com.handfree.app.agent.ActionApproval
import com.handfree.app.agent.DeviceAction
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.data.AppSettings
import com.handfree.app.session.SessionStore
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionControl
import com.handfree.app.voice.GeminiLiveSession
import java.util.concurrent.atomic.AtomicReference
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        instrumentation.runOnMainSync { Demonstration.discard(); SessionStore.finish() }
        if (::automation.isInitialized) {
            shell("settings put secure enabled_accessibility_services null")
            shell("settings put secure accessibility_enabled 0")
            waitFor("Previous Accessibility service did not unbind") { HandFreeAccessibilityService.current == null }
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
        assertTrue(staleTap.message, staleTap.message.contains("foreground window changed"))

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

    @Test fun standbyAndPauseBlockAllScreenAccess() = runBlocking {
        val screen = openFixture()
        val service = HandFreeAccessibilityService.current!!
        for (phase in listOf(SessionPhase.Standby, SessionPhase.Paused, SessionPhase.Connecting)) {
            withContext(Dispatchers.Main) {
                SessionStore.phase(phase)
                assertTrue(service.capture().availableApps.isEmpty())
                assertTrue(service.capture().nodes.isEmpty())
                assertNull(service.resolveLaunchableApp("Settings"))
                assertFalse(service.act(DeviceAction("home", "test"), screen).success)
                assertTrue(runCatching { service.captureImage(screen, live = true) }.isFailure)
            }
        }
    }

    @Test fun confirmedMultilineInsertionPreservesExistingText() = runBlocking {
        val test = instrumentation.context
        test.startActivity(Intent().setClassName(test.packageName, ScreenFixtureActivity::class.java.name)
            .putExtra("document", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val original = waitForSnapshot("Missing document cursor") { screen ->
            screen.nodes.any { it.editable && it.focused && it.multiline && it.selectionStart == 6 && it.label == "Start | end" }
        }
        automation.waitForIdle(400, 5_000)
        val body = original.nodes.single { it.editable && it.focused }
        val text = "বাংলা অনুচ্ছেদ।\nNext line "
        val action = DeviceAction("insert_text", "ডকুমেন্টে লিখব", body.id, text = text)
        val service = HandFreeAccessibilityService.current!!
        assertFalse(withContext(Dispatchers.Main) { service.act(action, original) }.success)
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(18_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                peer.speech("START"); peer.transcript("কার্সরে লেখো"); peer.speech("END")
                val args = Json.encodeToString(DeviceAction.serializer(), action)
                peer.call("too-early", "perform_action", args)
                assertTrue(peer.result("too-early").contains("get_screen"))
                peer.call("see-editor", "get_screen")
                assertTrue(peer.result("see-editor").contains("multiline"))
                peer.call("insert", "perform_action", args)
                val approval = SessionStore.state.first { it.approvalId != null }
                assertTrue(approval.confirmation!!.contains(text))
                assertEquals("Start | end", capture().nodes.single { it.editable }.label)
                withContext(Dispatchers.Main) { SessionStore.resolveApproval(approval.approvalId!!, true) }
                val result = peer.result("insert")
                assertTrue(result.substringBefore('\n'), result.contains("effect=insertion_verified"))
                if (android.os.Build.VERSION.SDK_INT >= 33) assertTrue(result.contains("editor cursor"))
                peer.call("duplicate", "perform_action", args)
                assertTrue(peer.result("duplicate").contains("Do not repeat"))
                val after = capture()
                assertTrue(after.sameWindowAs(original))
                assertEquals("Start $text| end", after.nodes.single { it.editable }.label)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun directPcmReachesAndroidAndQuietModeStaysSilent() = runBlocking {
        val pcm = ByteArray(19_200) { i -> if (i % 64 < 32) 4 else -4 }
        val encoded = Base64.encodeToString(pcm, Base64.NO_WRAP)
        val message = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"$encoded","mimeType":"audio/pcm;rate=24000"}}]},"outputTranscription":{"text":"voice fixture"},"turnComplete":true}}"""
        for (spoken in listOf(true, false)) {
            val peer = SimulatedLive(instrumentation.context.assets)
            peer.allowWake.complete(Unit)
            val total = kotlinx.coroutines.flow.MutableStateFlow(0)
            val settings = AppSettings(liveKey = "fixture-key", voiceOnly = true).let { if (spoken) it else it.copy(liveSpeakReplies = false) }
            val job = launch(Dispatchers.Main) {
                SessionStore.begin(SessionPhase.Connecting)
                GeminiLiveSession(context, settings, AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read,
                    onPcmWritten = { n -> total.value += n }).run()
            }
            try {
                withTimeout(15_000) {
                    assertTrue(peer.setup.await().contains("AUDIO"))
                    peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                    peer.speech("START"); peer.transcript("কেমন আছো"); peer.speech("END")
                    peer.receive(message)
                    SessionStore.state.first { it.events.any { e -> e.text == "voice fixture" } }
                    if (spoken) total.first { it >= pcm.size } else kotlinx.coroutines.delay(500)
                    assertEquals(if (spoken) pcm.size else 0, total.value)
                    peer.speech("START"); peer.transcript("বলে দাও"); peer.speech("END")
                    peer.receive(message)
                    val expected = if (spoken) pcm.size * 2 else pcm.size
                    total.first { it >= expected }
                    assertEquals(expected, total.value)
                    assertFalse(peer.frame.isCompleted)
                }
            } finally { job.cancelAndJoin() }
        }
    }

    @Test fun liveLoopWakesStreamsCancelsAndAcceptsACorrection() = runBlocking {
        val fixture = openFixture()
        val search = fixture.nodes.first { it.editable && !it.password && it.label.contains("Search fixture") }
        val peer = SimulatedLive(instrumentation.context.assets)
        val settings = AppSettings(liveKey = "fixture-key", liveWakeWord = true)
        val job = launch(Dispatchers.Main) {
            SessionStore.begin(SessionPhase.Connecting)
            GeminiLiveSession(context, settings, AccessibilityDevice(), onStop = SessionStore::finish,
                connect = peer::connect, pcmSource = peer::read).run()
        }
        try {
            withTimeout(30_000) {
                SessionStore.state.first { it.phase == SessionPhase.Standby }
                assertEquals(0, peer.connections)
                assertTrue(capture().nodes.isEmpty())
                peer.allowWake.complete(Unit)
                val setup = peer.setup.await()
                assertTrue(setup.contains("models/gemini-4-live"))
                assertFalse(setup.contains("fixture-key"))
                assertFalse(peer.audio.isCompleted || peer.frame.isCompleted)
                peer.receive("""{"setupComplete":{}}""")
                assertEquals("audio/pcm;rate=16000", peer.audio.await())
                assertEquals("image/jpeg", peer.frame.await())
                peer.speech("START")
                peer.transcript("একটু অপেক্ষা করো")
                peer.speech("END")
                peer.call("wait", "perform_action", """{"kind":"wait","description":"অপেক্ষা করছি"}""")
                SessionStore.state.first { it.phase == SessionPhase.Acting }
                peer.speech("START")
                peer.receive("""{"serverContent":{"interrupted":true}}""")
                peer.transcript("দাঁড়াও")
                peer.speech("END")
                peer.call("stale", "perform_action", """{"kind":"home","description":"হোম"}""")
                assertTrue(peer.result("stale").contains("Cancelled"))
                peer.speech("START")
                peer.transcript("সার্চে battery লেখো")
                peer.speech("END")
                peer.call("stale", "perform_action", """{"kind":"home","description":"হোম"}""")
                assertTrue(peer.result("stale").contains("Rejected"))
                peer.call("read", "get_screen")
                val screen = peer.result("read")
                assertTrue(screen.contains("Search fixture"))
                assertFalse(screen.contains("MASK_THIS_PASSWORD") || screen.contains("864275"))
                peer.call("correct", "perform_action",
                    """{"kind":"type_text","node_id":${search.id},"description":"লিখছি","text":"battery"}""")
                val result = peer.result("correct")
                assertTrue(result.contains("accepted=true; effect=text_visible"))
                assertTrue(capture().nodes.any { it.editable && it.label.contains("battery") })
                SessionStore.requestPause()
                peer.closed.await()
                SessionStore.state.first { it.phase == SessionPhase.Paused }
                assertTrue(capture().nodes.isEmpty())
                assertEquals(1, peer.connections)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun visibleNumberResolvesOnceAndPreservesApprovalRequirement() = runBlocking {
        val screen = openFixture()
        val service = HandFreeAccessibilityService.current!!
        val labels = withContext(Dispatchers.Main) { service.showNumbers(screen) } ?: error("No buttons")
        assertFalse(labels.contains("MASK_THIS_PASSWORD"))
        assertFalse(labels.contains("864275"))
        val number = labels.lineSequence().first { it.endsWith(": Send message") }.substringBefore(':').toInt()
        val bounds = screen.nodes.single { it.label == "Send message" }.bounds
        waitFor("Number badge did not render on the Send button") {
            val bitmap = automation.takeScreenshot() ?: return@waitFor false
            val shot = try { bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false) } finally { bitmap.recycle() }
                ?: return@waitFor false
            try {
                (maxOf(0, bounds.top) until minOf(bounds.bottom, shot.height) step 5).any { y ->
                    (maxOf(0, bounds.left) until minOf(bounds.right, shot.width) step 5).any { x ->
                        val color = shot.getPixel(x, y)
                        Color.red(color) in 20..28 && Color.green(color) in 54..62 && Color.blue(color) in 136..144
                    }
                }
            } finally { shot.recycle() }
        }
        withContext(Dispatchers.Main) {
            val fresh = service.capture()
            val target = service.takeNumber(number, fresh) ?: error("Number disappeared")
            assertEquals("Send message", target.label)
            assertNull(service.takeNumber(number, fresh))
            val rejected = service.act(DeviceAction("tap", "নম্বর $number", target.id), fresh)
            assertFalse(rejected.success)
            assertTrue(rejected.message.contains("approval"))
        }
    }

    @Test fun screenshotsMaskPasswordFieldsBeforeLeavingTheDevice() = runBlocking {
        openFixture()
        val snapshot = waitForSnapshot("Test password and OTP fields did not appear") { screen ->
            screen.nodes.count { it.password } == 2
        }
        assertFalse(snapshot.describe().contains("MASK_THIS_PASSWORD"))
        assertFalse(snapshot.describe().contains("864275"))
        val image = withContext(Dispatchers.Main) { HandFreeAccessibilityService.current!!.captureImage(snapshot) }
        val bytes = Base64.decode(image.base64, Base64.NO_WRAP)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            snapshot.nodes.filter { it.password }.forEach { node ->
                val x = ((node.bounds.left + node.bounds.right) / 2f * bitmap.width / snapshot.width).toInt()
                val y = ((node.bounds.top + node.bounds.bottom) / 2f * bitmap.height / snapshot.height).toInt()
                assertEquals(Color.BLACK, bitmap.getPixel(x, y))
            }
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
        waitForSnapshot("The swipe did not move the list") { screen -> screen.nodes.any { it.label == "List scrolled" } }

        val searchScreen = capture()
        val search = searchScreen.nodes.first { it.editable && !it.password && it.label.contains("Search fixture") }
        val typed = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("type_text", "লিখছি", search.id, text = "hello"), searchScreen)
        }
        assertTrue(typed.message, typed.success)
        val beforeEnter = waitForSnapshot("Search text was not set in the focused field") {
            it.nodes.any { node -> node.editable && node.focused && node.label.contains("hello") }
        }
        val typedSearch = beforeEnter.nodes.first { it.editable && it.label.contains("hello") }
        val enter = DeviceAction("press_enter", "সার্চ জমা", typedSearch.id)
        val approval = ActionApproval.request(enter, beforeEnter, SystemClock::elapsedRealtime) { true }
        val entered = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(enter, beforeEnter, approval)
        }
        assertTrue(entered.message, entered.success)
        waitForSnapshot("Search editor action was not delivered") { screen ->
            screen.nodes.any { it.label == "Editor action: ${EditorInfo.IME_ACTION_SEARCH}" }
        }

        val beforePassword = capture()
        val password = beforePassword.nodes.first { it.password }
        val blocked = withContext(Dispatchers.Main) {
            HandFreeAccessibilityService.current!!.act(DeviceAction("press_enter", "পাসওয়ার্ড জমা", password.id), beforePassword)
        }
        assertFalse(blocked.success)
    }

    @Test fun liveJpegIsMaskedAndSmallScrollMovesTheSelectedList() = runBlocking {
        val before = openFixture()
        val service = HandFreeAccessibilityService.current!!
        val image = withContext(Dispatchers.Main) { service.captureImage(before, live = true) }
        assertEquals("image/jpeg", image.mimeType)
        assertTrue(maxOf(image.width, image.height) <= 1152)
        val bytes = Base64.decode(image.base64, Base64.NO_WRAP)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            assertEquals(2, before.nodes.count { it.password })
            before.nodes.filter { it.password }.forEach { node ->
                val x = ((node.bounds.left + node.bounds.right) / 2f * bitmap.width / before.width).toInt()
                val y = ((node.bounds.top + node.bounds.bottom) / 2f * bitmap.height / before.height).toInt()
                val pixel = bitmap.getPixel(x, y)
                assertTrue(Color.red(pixel) < 8 && Color.green(pixel) < 8 && Color.blue(pixel) < 8)
            }
        } finally { bitmap.recycle() }
        // The screenshot temporarily hides the assistant, then restores its window. Let
        // Android rebuild its accessibility cache before choosing the next action's node.
        automation.waitForIdle(400, 5_000)
        val ready = waitForSnapshot("List unavailable after frame capture") { current ->
            current.sameWindowAs(before) && current.nodes.any { it.label == "Gesture-only list" }
        }
        val list = ready.nodes.first { it.label == "Gesture-only list" }
        val action = DeviceAction("scroll", "একটু নিচে", list.id, direction = "down", scrollAmount = .15f)
        val result = withContext(Dispatchers.Main) { service.act(action, ready) }
        assertTrue(result.message, result.success)
        val after = waitForSnapshot("Short scroll did not move list") { s -> s.nodes.any { it.label == "List scrolled" } }
        val anchor = ready.nodes.first { it.label == "List item 3" }
        val delta = anchor.bounds.top - after.nodes.first { it.label == anchor.label }.bounds.top
        assertTrue("Short scroll moved $delta px", delta in 1..((list.bounds.bottom - list.bounds.top) / 3))
    }

    @Test fun sensitiveTapRequiresFreshApprovalAtDispatch() = runBlocking {
        val before = openFixture()
        val send = before.nodes.first { it.label == "Send message" }
        val action = DeviceAction("tap", "Send the fixture message", send.id)
        val native = withContext(Dispatchers.Main) { HandFreeAccessibilityService.current!! }
        val denied = withContext(Dispatchers.Main) { native.act(action, before) }
        assertFalse(denied.success)
        assertTrue(denied.message, denied.message.contains("approval"))

        val approval = ActionApproval.request(action, before, SystemClock::elapsedRealtime) { true }
        val editor = before.nodes.first { it.editable && it.label.contains("Search fixture") }
        val draft = withContext(Dispatchers.Main) {
            native.act(DeviceAction("type_text", "Change the fixture draft", editor.id, text = "different draft"), before)
        }
        assertTrue(draft.message, draft.success)
        val afterEdit = waitForSnapshot("The fixture draft did not change") { screen ->
            screen.nodes.any { it.editable && it.label.contains("different draft") }
        }
        val stale = withContext(Dispatchers.Main) { native.act(action, before, approval) }
        assertFalse(stale.success)
        assertTrue(stale.message, stale.message.contains("approval"))
        val freshAction = action.copy(nodeId = afterEdit.nodes.first { it.label == "Send message" }.id)
        val freshApproval = ActionApproval.request(freshAction, afterEdit, SystemClock::elapsedRealtime) { true }
        val sent = withContext(Dispatchers.Main) { native.act(freshAction, afterEdit, freshApproval) }
        assertTrue(sent.message, sent.success)
        val afterSend = waitForSnapshot("The approved message was not sent") { screen -> screen.nodes.any { it.label == "Message sent in fixture" } }
        val repeated = withContext(Dispatchers.Main) { native.act(freshAction, afterSend, freshApproval) }
        assertFalse(repeated.success)
    }

    private fun precisionFixture(): ScreenSnapshot {
        val test = instrumentation.context
        test.startActivity(Intent().setClassName(test.packageName, ScreenFixtureActivity::class.java.name)
            .putExtra("precision", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitForSnapshot("Precision fixture missing") { s -> s.nodes.any { it.label == "Canvas ready" } && s.nodes.any { it.slider != null } }
        automation.waitForIdle(450, 5_000)
        return waitForSnapshot("Canvas missing") { s -> s.nodes.any { it.label == "Precision canvas" } }
    }

    @Test fun nativeSliderGridTwoFingerZoomAndConstrainedDrag() = runBlocking {
        val first = precisionFixture()
        val service = HandFreeAccessibilityService.current!!
        val level = first.nodes.single { it.slider != null }
        assertEquals(15, level.slider!!.percentage)
        val progress = DeviceAction("set_progress", "fixture level", level.id, percent = 55f)
        suspend fun approved(action: DeviceAction, screen: ScreenSnapshot) {
            val approval = ActionApproval.request(action, screen, SystemClock::elapsedRealtime) { true }
            val result = withContext(Dispatchers.Main) { service.act(action, screen, approval) }
            assertTrue("${action.kind}: ${result.message}", result.success)
        }
        assertFalse(withContext(Dispatchers.Main) { service.act(progress, first) }.success)
        approved(progress, first)
        val ready = waitForSnapshot("Slider readback failed") { it.nodes.any { n -> n.slider?.percentage == 55 } }
        val canvas = ready.nodes.single { it.label == "Precision canvas" }
        val grid = TargetGrid(ready, canvas.bounds, SystemClock.elapsedRealtime())
        assertTrue(withContext(Dispatchers.Main) { service.showGrid(grid) })
        waitFor("First grid did not render") { service.matchesGrid(grid) }
        val detail = checkNotNull(grid.zoom(5, SystemClock.elapsedRealtime()))
        assertTrue(withContext(Dispatchers.Main) { service.showGrid(detail) })
        waitFor("Nested grid did not render") { service.matchesGrid(detail) }
        assertFalse(service.matchesGrid(grid))
        withContext(Dispatchers.Main) { service.clearNumbers() }
        automation.waitForIdle(350, 4000)
        for ((kind, expected) in listOf("zoom_in" to "Zoomed in", "zoom_out" to "Zoomed out", "drag" to "Dragged right")) {
            val before = capture()
            val node = before.nodes.single { it.label == "Precision canvas" }
            val cy = (node.bounds.top + node.bounds.bottom) / (2f * before.height)
            val action = if (kind == "drag") DeviceAction(kind, expected, node.id, startX = .42f, startY = cy, endX = .55f, endY = cy)
                else DeviceAction(kind, expected, node.id)
            assertFalse(withContext(Dispatchers.Main) { service.act(action, before) }.success)
            approved(action, before)
            waitForSnapshot("Motion was not received: $kind") { it.nodes.any { n -> n.label == expected } }
            automation.waitForIdle(300, 4000)
        }
        assertFalse(withContext(Dispatchers.Main) { service.showGrid(grid) })
    }

    @Test fun teachingIsReadOnlyAndRequiresAReviewedResult() = runBlocking {
        val store = SettingsStore(context)
        val original = store.library()
        withContext(Dispatchers.Main) { SessionStore.finish(); Demonstration.start() }
        val before = precisionFixture()
        val service = HandFreeAccessibilityService.current!!
        val button = before.nodes.single { it.label == "Battery" }
        assertTrue("Cannot verify fixture version", context.versionOf(before.packageName) >= 0)
        waitFor("Demonstration never saw the pre-click screen") {
            var ready = false
            instrumentation.runOnMainSync { ready = Demonstration.readyFor(before) }
            ready
        }
        withContext(Dispatchers.Main) {
            assertFalse(service.act(DeviceAction("tap", "Battery", button.id), before).success)
            assertTrue(runCatching { service.captureImage(before, live = true) }.isFailure)
        }
        shell("input tap ${(button.bounds.left + button.bounds.right) / 2} ${(button.bounds.top + button.bounds.bottom) / 2}")
        waitForSnapshot("User tap did not arrive") { s -> s.nodes.any { it.label == "Battery saver" } }
        waitFor("No confirmed demonstration step") { Demonstration.draft.value?.steps?.size == 1 }
        withContext(Dispatchers.Main) { Demonstration.stop() }
        val path = checkNotNull(Demonstration.draft.value)
        assertEquals("Battery saver", path.steps.single().expected)
        assertFalse(SessionStore.state.value.active)
        assertEquals(original, store.library())
        try {
            store.updateLibrary { it.teach("Battery fixture", path) }
            withContext(Dispatchers.Main) { Demonstration.discard() }
            val saved = SettingsStore(context).library().paths.getValue("Battery fixture")
            assertNotNull(saved.next(before, path.version, path.language, 0))
            assertNull(saved.next(before, path.version + 1, path.language, 0))
        } finally { store.updateLibrary { original } }
        Unit
    }

    @Test fun providerSwitchStartsCleanAndRespectsScreenPermissions() = runBlocking {
        val first = SimulatedLive(instrumentation.context.assets)
        val next = SimulatedLive(instrumentation.context.assets)
        first.allowWake.complete(Unit)
        val fallback = LiveRoute("https://backup.invalid", "fixture-alternate", "alternate", screen = false, authorized = true, tested = true)
        val settings = AppSettings(liveKey = "fixture-key", liveRoutes = listOf(fallback),
            allowMedia = true, allowLibrary = true, liveScreenFrames = false)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, settings, AccessibilityDevice(), SessionStore::finish, connect = { url, key ->
                if (url == GOOGLE_LIVE) first.connect(url, key) else {
                    check(url == fallback.url && key == "fixture-alternate")
                    next.open()
                }
            }, pcmSource = first::read).run()
        }
        try {
            withTimeout(15_000) {
                assertTrue(first.setup.await().contains("edit_media"))
                first.receive("""{"setupComplete":{}}""")
                first.audio.await()
                first.receive("""{"sessionResumptionUpdate":{"resumable":true,"newHandle":"handle-for-google"}}""")
                first.speech("START"); first.transcript("fixture-private-goal"); first.speech("END")
                first.receive("""{"serverContent":{"turnComplete":true}}""")
                first.fail(429)
                val raw = next.setup.await()
                val setup = Json.parseToJsonElement(raw).jsonObject.getValue("setup").jsonObject
                assertFalse("tools" in setup)
                assertEquals("models/alternate", setup.getValue("model").jsonPrimitive.content)
                assertFalse(raw.contains("fixture-") || raw.contains("handle-for-google"))
                next.receive("""{"setupComplete":{}}""")
                next.audio.await()
                next.call("late", "perform_action", """{"kind":"home","description":"old"}""")
                assertTrue(next.result("late").contains("Rejected"))
                next.speech("START"); next.transcript("read screen"); next.speech("END")
                next.call("read", "get_screen")
                assertTrue(next.result("read").contains("does not permit"))
                next.call("notes", "library", """{"operation":"list"}""")
                assertTrue(next.result("notes").contains("does not permit"))
                assertFalse(next.frame.isCompleted)
                assertEquals(1, next.connections)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun thirtyCorrectionsCannotReuseCallsOrLateApprovals() = runBlocking {
        val initial = precisionFixture()
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val store = SettingsStore(context)
        val original = store.library()
        val settings = AppSettings(liveKey = "fixture-key", liveScreenFrames = false, allowLibrary = true)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, settings, AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(35_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                repeat(30) { i ->
                    peer.speech("START"); peer.transcript("পাঁচ সেকেন্ড অপেক্ষা করো"); peer.speech("END")
                    peer.call("wait$i", "perform_action", """{"kind":"wait","wait_ms":5000,"description":"অপেক্ষা"}""")
                    SessionStore.state.first { it.phase == SessionPhase.Acting }
                    peer.speech("START"); peer.receive("""{"serverContent":{"interrupted":true}}""")
                    peer.transcript("দাঁড়াও"); peer.speech("END")
                    peer.call("old$i", "perform_action", """{"kind":"home","description":"old"}""")
                    assertTrue(peer.result("old$i").contains("Cancelled"))
                    assertTrue("Cancelled correction $i changed the foreground window", initial.sameWindowAs(capture()))
                }
                peer.speech("START"); peer.transcript("মনে রাখো"); peer.speech("END")
                peer.call("remember", "library", """{"operation":"remember","name":"fixture","value":"নীল"}""")
                val stale = SessionStore.state.first { it.approvalId != null }.approvalId!!
                peer.receive("""{"toolCallCancellation":{"ids":["remember"]}}""")
                SessionStore.state.first { it.approvalId == null }
                withContext(Dispatchers.Main) { SessionStore.resolveApproval(stale, true) }
                peer.transcript("হ্যাঁ")
                peer.call("old0", "perform_action", """{"kind":"home","description":"old"}""")
                assertTrue(peer.result("old0").contains("Cancelled"))
                assertEquals(original, store.library())
                // Cancelling a private tool must not silently re-enable screen access.
                assertTrue("Private task leaked the screen after cancellation", capture().nodes.isEmpty())
                peer.speech("START"); peer.transcript("show canvas"); peer.speech("END")
                peer.call("verify-window", "get_screen")
                assertTrue(peer.result("verify-window").contains("Precision canvas"))
                assertTrue("A stale call or approval changed the foreground window", initial.sameWindowAs(capture()))
            }
        } finally { job.cancelAndJoin(); store.updateLibrary { original } }
        Unit
    }

    @Test fun localSoundCancelsAWaitButCannotStartAnotherAction() = runBlocking {
        precisionFixture()
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(12_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                peer.speech("START"); peer.transcript("wait"); peer.speech("END")
                peer.call("waiting", "perform_action", """{"kind":"wait","wait_ms":5000,"description":"waiting"}""")
                SessionStore.state.first { it.phase == SessionPhase.Acting }
                val at = SystemClock.elapsedRealtime()
                peer.injectOnset()
                SessionStore.state.first { it.phase == SessionPhase.Listening }
                assertTrue("Local hint took too long", SystemClock.elapsedRealtime() - at < 2000)
                assertTrue(peer.result("waiting").contains("Cancelled locally"))
                peer.call("sound-only", "perform_action", """{"kind":"home","description":"must not run"}""")
                assertTrue(peer.result("sound-only").contains("Cancelled"))
                peer.transcript("delayed transcript")
                peer.call("delayed", "get_screen")
                assertTrue(peer.result("delayed").contains("Cancelled"))
                peer.speech("START"); peer.transcript("show screen"); peer.speech("END")
                peer.call("fresh", "get_screen")
                assertTrue(peer.result("fresh").contains("Precision canvas"))
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun privateToolsDisableTheAccessibilityGateUntilAnotherInstruction() = runBlocking {
        val before = precisionFixture()
        val store = SettingsStore(context)
        val original = store.library()
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false, allowLibrary = true),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(15_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                peer.speech("START"); peer.transcript("মনে রাখো"); peer.speech("END")
                peer.call("save", "library", """{"operation":"remember","name":"fixture-color","value":"নীল"}""")
                val prompt = SessionStore.state.first { it.approvalId != null }.approvalId!!
                withContext(Dispatchers.Main) {
                    val service = HandFreeAccessibilityService.current!!
                    assertTrue(service.capture().nodes.isEmpty())
                    assertFalse(service.act(DeviceAction("home","blocked"), before).success)
                    SessionStore.resolveApproval(prompt,true)
                }
                assertEquals("Saved locally.",peer.result("save"))
                assertEquals("নীল",store.library().notes["fixture-color"])
                peer.call("leak", "get_screen")
                assertTrue(peer.result("leak").contains("suspended"))
                assertTrue(capture().nodes.isEmpty())
                peer.speech("START"); peer.transcript("show canvas"); peer.speech("END")
                peer.call("safe", "get_screen")
                assertTrue(peer.result("safe").contains("Precision canvas"))
                peer.receive("""{"serverContent":{"turnComplete":true}}""")
                peer.call("after-complete", "perform_action", """{"kind":"home","description":"late"}""")
                assertTrue(peer.result("after-complete").contains("Rejected"))
            }
        } finally { job.cancelAndJoin(); store.updateLibrary { original } }
        Unit
    }

    private suspend fun listenOnOpenConnection() {
        val before = SessionStore.state.value.taskId
        SessionStore.requestListen()
        SessionStore.state.first { it.taskId > before && it.phase == SessionPhase.Listening && it.approvalId == null }
    }

    @Test fun twelveCommandsAndRepeatedListenShareOneLiveSocket() = runBlocking {
        val original = precisionFixture()
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(25_000) {
                assertTrue(peer.setup.await().contains("contextWindowCompression"))
                withContext(Dispatchers.Main) { SessionStore.requestListen() } // setup still in flight
                peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                repeat(12) { i ->
                    if (i % 2 == 1) listenOnOpenConnection()
                    peer.speech("START"); peer.transcript("স্ক্রিন দেখো $i"); peer.speech("END")
                    peer.call("observe$i", "get_screen")
                    assertTrue(peer.result("observe$i").contains("Precision canvas"))
                    peer.call("work$i", "perform_action", """{"kind":"wait","wait_ms":200,"description":"wait $i"}""")
                    assertTrue(peer.result("work$i").startsWith("accepted=true"))
                    peer.receive("""{"usageMetadata":{"totalTokenCount":64000}}""")
                    peer.receive("""{"serverContent":{"turnComplete":true,"interactionStatus":"IN_PROGRESS"}}""")
                    peer.call("more$i", "get_screen")
                    assertTrue(peer.result("more$i").contains("Precision canvas"))
                    peer.receive("""{"usageMetadata":{"totalTokenCount":8000}}""")
                    peer.receive(if (i % 2 == 0) """{"serverContent":{"turnComplete":true,"interactionStatus":"IDLE"}}"""
                        else """{"serverContent":{"waitingForInput":true}}""")
                    SessionStore.state.first { it.phase == SessionPhase.Listening && it.events.lastOrNull()?.text == "স্ক্রিন দেখো $i" }
                    peer.call("stale$i", "perform_action", """{"kind":"home","description":"late"}""")
                    assertTrue(peer.result("stale$i").contains("Rejected"))
                }
                val before = peer.audioFrames.value
                peer.audioFrames.first { it > before }
                assertEquals(1, peer.connections)
                assertEquals(1, peer.setups)
                assertFalse(peer.closed.isCompleted)
                assertTrue(original.sameWindowAs(capture()))
                assertFalse(SessionStore.state.value.events.any { it.type == "connection" })
                android.util.Log.i("HandFree", "Live fixture: 12 commands, 12 waits, 6 listen taps, 24 get_screen calls, ${peer.connections} connection, ${peer.setups} setup")
            }
        } finally { job.cancelAndJoin() }
        Unit
    }

    @Test fun transcriptOnlyRelayRequiresNewSpeechAfterListen() = runBlocking {
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", voiceOnly = true),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(15_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                peer.transcript("প্রথম নির্দেশ")
                peer.call("original", "get_screen")
                assertTrue(peer.result("original").contains("does not permit"))
                peer.receive("""{"serverContent":{"waitingForInput":true}}""")
                SessionStore.state.first { it.phase == SessionPhase.Listening && it.events.any { e -> e.text == "প্রথম নির্দেশ" } }
                listenOnOpenConnection()
                peer.transcript("delayed words")
                peer.call("late", "get_screen")
                assertTrue(peer.result("late").contains("Cancelled"))
                val before = peer.audioFrames.value
                peer.audioFrames.first { it > before }
                peer.injectOnset()
                peer.audioFrames.first { it >= before + 6 }
                peer.call("noise", "get_screen")
                assertTrue(peer.result("noise").contains("Cancelled"))
                peer.transcript("পরের নির্দেশ")
                peer.call("fresh", "get_screen")
                assertTrue(peer.result("fresh").contains("does not permit"))
                assertEquals(1, peer.connections)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun listenCancelsBlockingWorkAndPrivateApprovalWithoutReconnecting() = runBlocking {
        precisionFixture()
        val store = SettingsStore(context)
        val original = store.library()
        val peer = SimulatedLive(instrumentation.context.assets)
        peer.allowWake.complete(Unit)
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false, allowLibrary = true),
                AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
        }
        try {
            withTimeout(20_000) {
                peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                peer.speech("START"); peer.transcript("একটু অপেক্ষা করো"); peer.speech("END")
                peer.call("block", "perform_action", """{"kind":"wait","wait_ms":5000,"description":"wait"}""")
                SessionStore.state.first { it.phase == SessionPhase.Acting }
                listenOnOpenConnection()
                assertTrue(peer.result("block").contains("Cancelled locally"))
                peer.transcript("late"); peer.speech("END")
                peer.receive("""{"serverContent":{"outputTranscription":{"text":"old reply"},"turnComplete":true}}""")
                peer.call("late", "get_screen")
                assertTrue(peer.result("late").contains("Cancelled"))
                assertFalse(SessionStore.state.value.events.any { it.text == "old reply" || it.text == "late" })
                peer.speech("START"); peer.transcript("মনে রাখো"); peer.speech("END")
                peer.call("save", "library", """{"operation":"remember","name":"listen-fixture","value":"নীল"}""")
                val id = SessionStore.state.first { it.approvalId != null }.approvalId!!
                listenOnOpenConnection()
                assertTrue(peer.result("save").contains("Cancelled locally"))
                withContext(Dispatchers.Main) { SessionStore.resolveApproval(id, true) }
                listenOnOpenConnection()
                assertTrue(capture().nodes.isEmpty())
                val before = peer.audioFrames.value
                peer.audioFrames.first { it > before }
                peer.speech("START"); peer.transcript("স্ক্রিন দেখো"); peer.speech("END")
                for (reused in listOf("save", "late", "block")) {
                    peer.call(reused, "get_screen")
                    assertTrue(peer.result(reused).contains("Rejected"))
                }
                peer.call("new", "get_screen")
                assertTrue(peer.result("new").contains("Precision canvas"))
                assertEquals(original, store.library())
                assertEquals(1, peer.connections)
                assertFalse(peer.closed.isCompleted)
            }
        } finally { job.cancelAndJoin(); store.updateLibrary { original } }
        Unit
    }

    @Test fun networkLossResumesOnceThenPauseRequiresCleanSetup() = runBlocking {
        val peers = List(3) { SimulatedLive(instrumentation.context.assets) }
        peers.first().allowWake.complete(Unit)
        var connections = 0
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", voiceOnly = true),
                AccessibilityDevice(), SessionStore::finish, connect = { _, _ -> peers[connections++].open() }, pcmSource = peers.first()::read).run()
        }
        try {
            withTimeout(18_000) {
                val first = peers[0]
                first.setup.await(); first.receive("""{"setupComplete":{}}"""); first.audio.await()
                first.receive("""{"sessionResumptionUpdate":{"newHandle":"fixture-keep","resumable":true}}""")
                first.receive("""{"usageMetadata":{"totalTokenCount":98000}}""")
                first.receive("""{"serverContent":{"turnComplete":true}}""")
                first.call("barrier", "get_screen")
                assertTrue(first.result("barrier").contains("Rejected"))
                listenOnOpenConnection()
                first.disconnect(1006)
                SessionStore.state.first { it.events.any { e -> e.type == "connection" && e.text.contains("1006") } }
                SessionStore.requestListen()
                val second = peers[1]
                assertTrue(second.setup.await().contains("fixture-keep"))
                assertFalse(SessionStore.state.value.events.any { it.text.contains("private fixture detail") })
                second.receive("""{"setupComplete":{}}"""); second.audio.await()
                second.call("before-new-speech", "perform_action", """{"kind":"home","description":"old"}""")
                assertTrue(second.result("before-new-speech").contains("Rejected"))
                SessionStore.requestPause()
                second.closed.await()
                SessionStore.state.first { it.phase == SessionPhase.Paused }
                SessionStore.requestListen()
                val last = peers[2]
                assertFalse(last.setup.await().contains("fixture-keep"))
                last.receive("""{"setupComplete":{}}"""); last.audio.await()
                assertEquals(3, connections)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun repeatedSendFailuresAndQueueOverloadStopAtThreeRetries() = runBlocking {
        val peers = List(4) { SimulatedLive(instrumentation.context.assets) }
        peers.first().allowWake.complete(Unit)
        var connections = 0
        val job = async(Dispatchers.Main) {
            try {
                GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", voiceOnly = true),
                    AccessibilityDevice(), SessionStore::finish, connect = { _, _ -> peers[connections++].open() }, pcmSource = peers.first()::read).run()
                null
            } catch (error: ProviderException) { error.message }
        }
        try {
            withTimeout(30_000) {
                val started = SystemClock.elapsedRealtime()
                peers.forEachIndexed { index, peer ->
                    peer.setup.await(); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                    if (index % 2 == 0) peer.rejectAudio = true else peer.queued = 900_000L
                    peer.closed.await()
                }
                assertTrue(job.await().orEmpty().contains("চেষ্টা থামিয়েছি"))
                assertTrue(SystemClock.elapsedRealtime() - started >= 10_900L)
                assertEquals(4, connections)
                assertEquals(3, SessionStore.state.value.events.count { it.type == "connection" })
            }
        } finally { job.cancelAndJoin() }
    }

    @Test fun wakeIdleTimerRespectsProcessingAndKeepLiveChoice() = runBlocking {
        for (keep in listOf(false, true)) {
            val peer = SimulatedLive(instrumentation.context.assets)
            withContext(Dispatchers.Main) { SessionStore.begin(SessionPhase.Connecting) }
            val job = launch(Dispatchers.Main) {
                GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveWakeWord = true,
                    keepLiveAfterWake = keep, voiceOnly = true), AccessibilityDevice(), SessionStore::finish, peer::connect, peer::read).run()
            }
            try {
                withTimeout(90_000) {
                    SessionStore.state.first { it.phase == SessionPhase.Standby }
                    assertEquals(0, peer.connections)
                    SessionStore.requestListen()
                    peer.setup.await(); peer.allowWake.complete(Unit); peer.receive("""{"setupComplete":{}}"""); peer.audio.await()
                    peer.speech("START"); peer.transcript("প্রথম নির্দেশ"); peer.speech("END")
                    val status = if (keep) "IDLE" else "IN_PROGRESS"
                    peer.receive("""{"serverContent":{"turnComplete":true,"interactionStatus":"$status"}}""")
                    assertNull("Wake socket closed too early (keep=$keep)", withTimeoutOrNull(32_000L) { peer.closed.await() })
                    peer.receive("""{"serverContent":{"turnComplete":true,"interactionStatus":"IDLE"}}""")
                    peer.speech("START"); peer.transcript("পরের নির্দেশ"); peer.speech("END")
                    peer.call("check", "get_screen")
                    assertTrue(peer.result("check").contains("does not permit"))
                    peer.receive("""{"serverContent":{"turnComplete":true,"interactionStatus":"IDLE"}}""")
                    if (!keep) {
                        peer.closed.await()
                        SessionStore.state.first { it.phase == SessionPhase.Standby }
                        assertTrue(SessionStore.state.value.events.any { it.text.contains("ফোনেই ডাক শুনছি") })
                    }
                    assertEquals(1, peer.connections)
                }
            } finally { job.cancelAndJoin() }
        }
    }

    @Test fun goAwayWaitsForProcessingButExpiredResumptionStartsFresh() = runBlocking {
        precisionFixture()
        val peers = List(3) { SimulatedLive(instrumentation.context.assets) }
        peers.first().allowWake.complete(Unit)
        var connections = 0
        val job = launch(Dispatchers.Main) {
            GeminiLiveSession(context, AppSettings(liveKey = "fixture-key", liveScreenFrames = false),
                AccessibilityDevice(), SessionStore::finish, connect = { _, _ -> peers[connections++].open() }, pcmSource = peers.first()::read).run()
        }
        try {
            withTimeout(15_000) {
                val first = peers[0]
                first.setup.await(); first.receive("""{"setupComplete":{}}"""); first.audio.await()
                first.receive("""{"sessionResumptionUpdate":{"newHandle":"resume-test","resumable":true}}""")
                first.receive("""{"usageMetadata":{"totalTokenCount":61000}}""")
                first.receive("""{"serverContent":{"outputTranscription":{"text":"working"},"turnComplete":true,"interactionStatus":"IN_PROGRESS"},"goAway":{"timeLeft":"0.5s"}}""")
                val second = peers[1]
                assertTrue(second.setup.await().contains("resume-test"))
                assertTrue(first.closed.isCompleted)
                assertEquals(2,connections)
                second.receive("""{"error":{"status":"INVALID_ARGUMENT"}}""")
                val third = peers[2]
                assertFalse(third.setup.await().contains("resume-test"))
                third.receive("""{"setupComplete":{}}"""); third.audio.await()
                third.call("old", "perform_action", """{"kind":"home","description":"old"}""")
                assertTrue(third.result("old").contains("Rejected"))
                assertEquals(3,connections)
                SessionStore.requestPause()
                third.closed.await()
                SessionStore.state.first { it.phase == SessionPhase.Paused }
                assertTrue(capture().nodes.isEmpty())
            }
        } finally { job.cancelAndJoin() }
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
        instrumentation.runOnMainSync {
            snapshot.set(HandFreeAccessibilityService.current?.capture() ?: ScreenSnapshot("unavailable", emptyList()))
        }
        return snapshot.get()
    }

    private fun openFixture(): ScreenSnapshot {
        val testContext = instrumentation.context
        testContext.startActivity(Intent().setClassName(testContext.packageName, ScreenFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        fun ready(screen: ScreenSnapshot) = screen.packageName == testContext.packageName &&
            screen.nodes.any { it.label == "Gesture-only list" } && screen.nodes.any { it.focused && it.label.contains("Search fixture") }
        waitForSnapshot("Fixture did not come to the foreground", ::ready)
        automation.waitForIdle(400, 5_000)
        return waitForSnapshot("Fixture did not settle", ::ready)
    }

    private fun waitForSnapshot(message: String, condition: (ScreenSnapshot) -> Boolean): ScreenSnapshot {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        var snapshot = capture()
        while (!condition(snapshot) && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(150)
            snapshot = capture()
        }
        if (!condition(snapshot)) {
            shell("mkdir -p /sdcard/Download/hand-free-screenshots")
            shell("screencap -p /sdcard/Download/hand-free-screenshots/fixture-failure.png")
            fail("$message: ${snapshot.packageName}; ${snapshot.note}; ${snapshot.nodes.take(3).map { it.label }}")
        }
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
