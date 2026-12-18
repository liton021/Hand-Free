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
}
