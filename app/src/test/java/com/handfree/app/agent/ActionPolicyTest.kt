package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class ActionPolicyTest {
    @Test fun `recognizes a send label inside a clickable container`() {
        val screen = ScreenSnapshot("chat.app", listOf(
            ScreenNode(1, "", clickable = true, path = listOf(0)),
            ScreenNode(2, "Send", path = listOf(0, 0)),
        ))
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("tap", "পাঠাব", 1), screen).risk)
    }

    @Test fun `recognizes Bengali sensitive labels`() {
        listOf("পাঠান", "মুছে ফেলুন", "কল করুন").forEach { label ->
            val screen = ScreenSnapshot("example.app", listOf(ScreenNode(1, label)))
            assertEquals(label, ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("tap", "কাজ", 1), screen).risk)
        }
    }

    @Test fun `checks the clickable parent when a child label delegates the tap`() {
        val screen = ScreenSnapshot("shop.app", listOf(
            ScreenNode(1, "Buy", clickable = true, path = listOf(0)),
            ScreenNode(2, "Continue", path = listOf(0, 0)),
        ))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(DeviceAction("tap", "এগোব", 2), screen).risk)
    }

    @Test fun `unrelated sensitive text does not block navigation`() {
        val screen = ScreenSnapshot("chat.app", listOf(
            ScreenNode(1, "Search", path = listOf(0)), ScreenNode(2, "Send", path = listOf(1)),
        ))
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("tap", "খুঁজছি", 1), screen).risk)
    }

    @Test fun `system consent cannot be automated`() {
        val screen = ScreenSnapshot("com.google.android.permissioncontroller", listOf(ScreenNode(1, "Allow")))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(DeviceAction("tap", "অনুমতি", 1), screen).risk)
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("back", "ফিরছি"), screen).risk)
    }

    @Test fun `protected Android settings and icons in messaging apps do not depend on the model flag`() {
        val chat = ScreenSnapshot("com.whatsapp", listOf(ScreenNode(1, "", clickable = true)))
        val tap = DeviceAction("tap", "Click", 1)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(tap, chat).risk)
        val settings = ScreenSnapshot("com.android.settings", listOf(
            ScreenNode(1, "Use service", clickable = true),
            ScreenNode(2, "Hand Free", path = listOf(1)),
        ))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(tap, settings).risk)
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
        assertNull(VoiceCommands.approval("করো"))
    }

    @Test fun `approval tolerates natural speech but not mixed or long sentences`() {
        assertEquals(true, VoiceCommands.approval("হ্যাঁ, করো।"))
        assertEquals(true, VoiceCommands.approval("yes please"))
        assertEquals(false, VoiceCommands.approval("না, বাতিল করো"))
        assertEquals(false, VoiceCommands.approval("no thanks"))
        assertNull(VoiceCommands.approval("হ্যাঁ না"))
        assertEquals(false, VoiceCommands.approval("ঠিক নয়"))
        assertNull(VoiceCommands.approval("হয়তো এটা করা যেতে পারে চিন্তা করে দেখি"))
        assertNull(VoiceCommands.approval(""))
        assertEquals(false, VoiceCommands.approval("থামো"))
    }

    @Test fun `approval prompt names the action and both answers`() {
        val prompt = VoiceApproval.prompt("অ্যাপ: YouTube\nসাবস্ক্রাইব করুন")
        assertTrue(prompt.contains("YouTube"))
        assertTrue(prompt.contains("হ্যাঁ"))
        assertTrue(prompt.contains("না"))
        assertEquals(prompt, VoiceCommands.confirmationPrompt("অ্যাপ: YouTube\nসাবস্ক্রাইব করুন"))
    }

    @Test fun `risk tiers separate navigation notify confirm and user-only work`() {
        val screen = ScreenSnapshot("com.example.app", listOf(
            ScreenNode(1, "Search", clickable = true),
            ScreenNode(2, "Send", clickable = true, path = listOf(1)),
        ), availableApps = "Example=com.example.app")
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("scroll", "স্ক্রল", direction = "down"), screen).risk)
        val url = ActionPolicy.assess(DeviceAction("open_url", "পেজ খুলি", url = "https://example.com/a"), screen)
        assertEquals(ActionRisk.Notify, url.risk)
        assertTrue(url.summary.contains("Example"))
        val send = ActionPolicy.assess(DeviceAction("tap", "পাঠাব", 2), screen)
        assertEquals(ActionRisk.Confirm, send.risk)
        assertTrue(send.summary.contains("Send"))
        val password = ActionPolicy.assess(DeviceAction("type_text", "লিখব", 1, text = "1234"), screen.copy(nodes = listOf(ScreenNode(1, "field", editable = true, password = true))))
        assertEquals(ActionRisk.UserOnly, password.risk)
    }

    @Test fun `payment submission is user-only but the agent can fill details`() {
        val bank = ScreenSnapshot("com.example.bank", listOf(
            ScreenNode(1, "Continue", clickable = true, path = listOf(0)),
            ScreenNode(2, "Amount", editable = true, path = listOf(1)),
        ))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(DeviceAction("tap", "এগোব", 1), bank).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(DeviceAction("press_enter", "জমা দিচ্ছি", 2), bank).risk)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("type_text", "লিখছি", 2, text = "10"), bank).risk)
        assertEquals(ActionRisk.Auto, ActionPolicy.assess(DeviceAction("scroll", "স্ক্রল", direction = "down"), bank).risk)
        val checkout = ScreenSnapshot("com.android.chrome", listOf(ScreenNode(1, "পেমেন্ট করুন", clickable = true)))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(DeviceAction("tap", "এগোব", 1, sensitive = true), checkout).risk)
    }

    @Test fun `enter in the browser address bar notifies but form submissions ask`() {
        val chrome = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "Query", viewId = "com.android.chrome:id/url_bar", editable = true),
            ScreenNode(2, "Query", viewId = "form_input", editable = true),
        ))
        assertEquals(ActionRisk.Notify, ActionPolicy.assess(DeviceAction("press_enter", "খুঁজছি", 1), chrome).risk)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(DeviceAction("press_enter", "জমা", 2), chrome).risk)
    }

    @Test fun `confirmation summary includes typed text only when asked`() {
        val screen = ScreenSnapshot("com.example.chat", listOf(ScreenNode(1, "Message", editable = true)), availableApps = "Chat=com.example.chat")
        val action = DeviceAction("type_text", "উত্তর লিখছি", 1, text = "আমি আসছি")
        val brief = ActionPolicy.summarize(action, screen)
        assertTrue(brief.startsWith("অ্যাপ: Chat\n"))
        assertFalse(brief.contains("আমি আসছি"))
        assertTrue(ActionPolicy.summarize(action, screen, includeText = true).contains("আমি আসছি"))
    }

    @Test fun `open url accepts only plain web links`() {
        assertNull(DeviceAction("open_url", "খুলি", url = "https://example.com/page").validationError())
        assertNull(DeviceAction("open_url", "খুলি", url = "http://example.com").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "javascript:alert(1)").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "file:///data/local/tmp/x").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "https://exa mple.com").validationError())
        assertNotNull(DeviceAction("open_url", "খুলি", url = "https://account@example.com").validationError())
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
            ScreenNode(1, "https://example.com/article", viewId = "com.android.chrome:id/url_bar", editable = true),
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

    @Test fun `dynamic page remaps only an unchanged target in the same window`() {
        val old = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "Ad banner"),
            ScreenNode(2, "Open article", viewId = "link", bounds = Bounds(0, 100, 300, 140), path = listOf(0, 1)),
        ))
        val target = old.nodes[1]
        // An unrelated node entered the observation and changed display IDs, not the tree path.
        val shifted = ScreenSnapshot("com.android.chrome", listOf(
            ScreenNode(1, "New ad"),
            ScreenNode(2, "Ad banner"),
            target.copy(id = 3),
        ))
        assertEquals(3, shifted.remap(target)?.id)
        assertFalse(old.sameScreenAs(shifted))
        assertFalse(old.sameWindowAs(shifted.copy(windowId = 42)))
        assertNull(shifted.copy(nodes = listOf(target.copy(path = listOf(0, 2)))).remap(target))
        assertNull(shifted.copy(nodes = listOf(target.copy(bounds = Bounds(0, 400, 300, 440)))).remap(target))
        assertNull(shifted.copy(nodes = listOf(target.copy(label = "Different target"))).remap(target))
    }

    @Test fun `settle time follows the action instead of one fixed delay`() {
        assertTrue(DeviceAction("scroll", "স্ক্রল", direction = "down").settleMillis() < DeviceAction("open_url", "খুলি", url = "https://example.com").settleMillis())
        assertTrue(DeviceAction("tap", "চাপ", 1).settleMillis() < DeviceAction("press_enter", "সার্চ", 1).settleMillis())
        assertEquals(0L, DeviceAction("wait", "অপেক্ষা").settleMillis())
    }
}
