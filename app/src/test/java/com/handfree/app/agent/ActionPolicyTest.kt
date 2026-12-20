package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class ActionPolicyTest {
    @Test fun `recognizes a send label inside a clickable container`() {
        val screen = ScreenSnapshot("chat.app", listOf(
            ScreenNode(1, "", clickable = true, path = listOf(0)),
            ScreenNode(2, "Send", path = listOf(0, 0)),
        ))
        assertEquals(ActionDecision.Confirm, ActionPolicy.decide(DeviceAction("tap", "পাঠাব", 1), screen))
    }

    @Test fun `recognizes Bengali sensitive labels`() {
        listOf("পাঠান", "মুছে ফেলুন", "কল করুন", "পেমেন্ট করুন").forEach { label ->
            val screen = ScreenSnapshot("example.app", listOf(ScreenNode(1, label)))
            assertEquals(label, ActionDecision.Confirm, ActionPolicy.decide(DeviceAction("tap", "কাজ", 1), screen))
        }
    }

    @Test fun `checks the clickable parent when a child label delegates the tap`() {
        val screen = ScreenSnapshot("shop.app", listOf(
            ScreenNode(1, "Buy", clickable = true, path = listOf(0)),
            ScreenNode(2, "Continue", path = listOf(0, 0)),
        ))
        assertEquals(ActionDecision.Confirm, ActionPolicy.decide(DeviceAction("tap", "এগোব", 2), screen))
    }

    @Test fun `unrelated sensitive text does not block navigation`() {
        val screen = ScreenSnapshot("chat.app", listOf(
            ScreenNode(1, "Search", path = listOf(0)), ScreenNode(2, "Send", path = listOf(1)),
        ))
        assertEquals(ActionDecision.Allow, ActionPolicy.decide(DeviceAction("tap", "খুঁজছি", 1), screen))
    }

    @Test fun `system consent cannot be automated`() {
        val screen = ScreenSnapshot("com.google.android.permissioncontroller", listOf(ScreenNode(1, "Allow")))
        assertEquals(ActionDecision.Block, ActionPolicy.decide(DeviceAction("tap", "অনুমতি", 1), screen))
        assertEquals(ActionDecision.Allow, ActionPolicy.decide(DeviceAction("back", "ফিরছি"), screen))
    }

    @Test fun `password contents are absent from the model observation`() {
        val screen = ScreenSnapshot("example.app", listOf(ScreenNode(1, "TOP_SECRET", viewId = "secret_id", password = true)))
        assertFalse(screen.describe().contains("TOP_SECRET"))
        assertFalse(screen.describe().contains("secret_id"))
        assertTrue(screen.describe().contains("[password hidden]"))
    }

    @Test fun `changed screen produces a different observation token`() {
        val first = ScreenSnapshot("example.app", listOf(ScreenNode(1, "Buy")))
        assertNotEquals(first.token, first.copy(nodes = listOf(ScreenNode(1, "Purchased"))).token)
        assertNotEquals(first.token, first.copy(packageName = "other.app").token)
    }

    @Test fun `validation rejects missing targets and offscreen gestures`() {
        assertNotNull(DeviceAction("tap", "ক্লিক").validationError())
        assertNotNull(DeviceAction("swipe", "স্ক্রল", startX = 0f, startY = 0.5f, endX = 0.5f, endY = 0.8f).validationError())
        assertNull(DeviceAction("swipe", "স্ক্রল", startX = 0.5f, startY = 0.8f, endX = 0.5f, endY = 0.2f).validationError())
    }

    @Test fun `voice commands require a clear approval or stop phrase`() {
        assertTrue(VoiceCommands.isStop("থামো।"))
        assertTrue(VoiceCommands.isStop("Stop!"))
        assertFalse(VoiceCommands.isStop("স্টপওয়াচ খুলে দাও"))
        assertEquals(true, VoiceCommands.approval("হ্যাঁ"))
        assertEquals(false, VoiceCommands.approval("না"))
        assertNull(VoiceCommands.approval("মনে হয়"))
    }

    @Test fun `risk tiers separate navigation notify confirm and user-only work`() {
        val screen = ScreenSnapshot("com.example.app", listOf(
            ScreenNode(1, "Search", clickable = true),
            ScreenNode(2, "Send", clickable = true, path = listOf(1)),
        ), availableApps = "Example=com.example.app")
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("scroll", "স্ক্রল", direction = "down"), screen).risk)
        val url = ActionPolicy.assess(DeviceAction("open_url", "পেজ খুলি", url = "https://example.com/a"), screen)
        assertEquals(ActionRisk.Notify, url.risk)
        assertEquals(ActionDecision.Allow, url.decision)
        assertTrue(url.summary.contains("Example"))
        val send = ActionPolicy.assess(DeviceAction("tap", "পাঠাব", 2), screen)
        assertEquals(ActionRisk.Confirm, send.risk)
        assertTrue(send.summary.contains("Send"))
        val password = ActionPolicy.assess(DeviceAction("type_text", "লিখব", 1, text = "1234"), screen.copy(nodes = listOf(ScreenNode(1, "field", editable = true, password = true))))
        assertEquals(ActionRisk.UserOnly, password.risk)
        assertEquals(ActionDecision.Block, password.decision)
    }

    @Test fun `banking apps confirm taps and enter but still allow scrolling`() {
        val bank = ScreenSnapshot("com.example.bank", listOf(ScreenNode(1, "Continue", clickable = true)))
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("tap", "এগোব", 1), bank).risk)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("press_enter", "জমা দিচ্ছি", 1), bank).risk)
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("scroll", "স্ক্রল", direction = "down"), bank).risk)
        assertEquals(ActionRisk.Notify, ActionPolicy.assess(DeviceAction("press_enter", "খুঁজছি", 1), ScreenSnapshot("com.android.chrome", listOf(ScreenNode(1, "query", editable = true)))).risk)
    }

    @Test fun `confirmation summary includes typed text only when asked`() {
        val screen = ScreenSnapshot("com.example.chat", listOf(ScreenNode(1, "Message", editable = true)), availableApps = "Chat=com.example.chat")
        val action = DeviceAction("type_text", "উত্তর লিখছি", 1, text = "আমি আসছি")
        val brief = ActionPolicy.summarize(action, screen)
        assertTrue(brief.startsWith("Chat: "))
        assertFalse(brief.contains("আমি আসছি"))
        assertTrue(ActionPolicy.summarize(action, screen, includeText = true).contains("আমি আসছি"))
    }

    @Test fun `open url accepts only plain web links`() {
        assertNull(DeviceAction("open_url", "খুলি", url = "https://example.com/page").validationError())
        assertNull(DeviceAction("open_url", "খুলি", url = "http://example.com").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "javascript:alert(1)").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "file:///data/local/tmp/x").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "https://exa mple.com").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি").validationError())
    }

    @Test fun `press enter requires a node and browsers are recognized`() {
        assertNotNull(DeviceAction("press_enter", "সার্চ করি").validationError())
        assertNull(DeviceAction("press_enter", "সার্চ করি", 1).validationError())
        assertTrue(BrowserProfile.find("com.android.chrome").isBrowser)
        assertEquals(220, BrowserProfile.find("com.android.chrome").maxNodes)
        assertTrue(BrowserProfile.find("org.example.app", "Firefox").isBrowser)
        assertFalse(BrowserProfile.find("com.android.settings", "Settings").isBrowser)
        assertEquals(120, BrowserProfile.find("com.android.settings").maxNodes)
    }

    @Test fun `browser page text keeps the address bar and visible reading order`() {
        val page = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "https://example.com/article", editable = true),
            ScreenNode(2, "Article title", viewId = "title"),
            ScreenNode(3, "First paragraph"),
            ScreenNode(4, "Read more", clickable = true),
            ScreenNode(5, "SECRET", password = true),
        ), availableApps = "Chrome=com.android.chrome")
        val text = page.pageText()
        assertTrue(text.contains("Address/search box: https://example.com/article"))
        assertTrue(text.contains("Title: Article title"))
        assertTrue(text.indexOf("First paragraph") < text.indexOf("[button] Read more"))
        assertFalse(text.contains("SECRET"))
        assertTrue(page.isBrowserScreen())
    }

    @Test fun `dynamic page remaps an unchanged target and rejects ambiguous or changed ones`() {
        val old = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "Ad banner"),
            ScreenNode(2, "Open article", viewId = "link", bounds = Bounds(0, 100, 300, 140), path = listOf(0, 1)),
        ))
        val target = old.nodes[1]
        // An ad appeared above: the same link now has a new ID and path but the same identity.
        val shifted = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "New ad"),
            ScreenNode(2, "Ad banner"),
            ScreenNode(3, "Open article", viewId = "link", bounds = Bounds(0, 100, 300, 140), path = listOf(0, 2)),
        ))
        assertEquals(3, shifted.remap(target)?.id)
        // Two identical-looking entries: refuse to guess.
        val duplicated = shifted.copy(nodes = shifted.nodes + ScreenNode(4, "Open article", viewId = "link", bounds = Bounds(0, 400, 300, 440)))
        assertNull(duplicated.remap(target))
        // Same ID but a different element: reject.
        val changed = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "Ad banner"),
            ScreenNode(2, "Different target", viewId = "other", bounds = Bounds(0, 100, 300, 140)),
        ))
        assertNull(changed.remap(target))
    }

    @Test fun `settle time follows the action instead of one fixed delay`() {
        assertTrue(DeviceAction("scroll", "স্ক্রল", direction = "down").settleMillis() < DeviceAction("open_url", "খুলি", url = "https://example.com").settleMillis())
        assertTrue(DeviceAction("tap", "চাপ", 1).settleMillis() < DeviceAction("press_enter", "সার্চ", 1).settleMillis())
        assertEquals(0L, DeviceAction("wait", "অপেক্ষা").settleMillis())
    }
}
