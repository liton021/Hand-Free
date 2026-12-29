package com.handfree.app.agent

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LiveControlTest {
    @Test fun `numbered controls follow screen order and expire on changes`() {
        val top = ScreenNode(77, "Edit", bounds = Bounds(100, 10, 200, 90), clickable = true)
        val other = top.copy(id = 4, bounds = Bounds(40, 180, 140, 230))
        val screen = ScreenSnapshot("app", listOf(other, top, top.copy(id = 3, password = true)), width = 720, height = 1600)
        val numbers = NumberedControls.create(screen, 100)!!
        assertEquals(listOf(top, other), numbers.buttons)
        assertEquals(top, numbers.resolve(1, screen, 110))
        assertNull(numbers.resolve(77, screen, 110))
        assertNull(numbers.resolve(2, screen.copy(windowId = 8), 210))
        assertNull(numbers.resolve(2, screen.copy(nodes = listOf(top)), 220))
        assertNull(numbers.resolve(1, screen, 15_100))
        assertNull(NumberedControls.create(screen.copy(protectedWindow = true), 100))
    }
    @Test fun `a stopped task cannot dispatch a delayed action even after the next task starts`() = runTest {
        val owner = LiveControl()
        assertNull(owner.start("pre-speech", true))
        owner.userSpoke()
        val old = owner.start("old", true)!!
        val recorded = mutableListOf<String>()
        val delayed = async {
            delay(5_000)
            if (owner.valid(old)) recorded += "Display"
            owner.finish(old)
        }
        delay(500)
        owner.invalidate()
        assertNull(owner.start("late", true))
        owner.userSpoke()
        val next = owner.start("fresh", true)!!
        delayed.await()
        if (owner.valid(next)) recorded += "Battery"
        assertEquals(listOf("Battery"), recorded)
    }

    @Test fun `cancellations can precede calls and replayed writes stay blocked`() {
        val owner = LiveControl()
        owner.userSpoke()
        assertFalse(owner.cancel("future"))
        assertNull(owner.start("future", true))
        val first = owner.start("tap", true)!!
        owner.reject("late-rejected")
        owner.reject("tap")
        assertTrue(owner.valid(first))
        assertNull(owner.start("overlap", true))
        assertFalse(owner.cancel("other"))
        assertTrue(owner.valid(first))
        assertTrue(owner.cancel("tap"))
        assertFalse(owner.valid(first))
        owner.userSpoke()
        assertNull(owner.start("late-rejected", true))
        assertNull(owner.start("tap", true))
        val action = owner.start("send", true)!!
        owner.finish(action)
        owner.invalidate()
        owner.userSpoke()
        assertNull(owner.start("send", true))
        assertNull(owner.start("", true))
    }

    @Test fun `an instruction has a finite action budget`() {
        val owner = LiveControl()
        owner.userSpoke()
        repeat(24) { owner.finish(owner.start("step-$it", true)!!) }
        assertNull(owner.start("extra", true))
        owner.userSpoke()
        assertNotNull(owner.start("new", true))
    }

    @Test fun `a frame refresh cannot exceed one jpeg per second and an unchanged tree is inspected again`() {
        val budget = LiveFrameBudget()
        assertTrue(budget.due(100, false))
        budget.sent(100)
        budget.afterAction()
        assertFalse(budget.due(1099, true))
        assertTrue(budget.due(1100, false))
        budget.sent(1100)
        assertFalse(budget.due(2100, false))
        assertTrue(budget.due(3100, false))
        budget.inspected(3100)
        assertFalse(budget.due(3140, true))
    }

    @Test fun `Android acceptance is separate from observed outcome`() {
        val before = ScreenSnapshot("app", listOf(ScreenNode(1, "old", editable = true)))
        val accepted = ActionResult(true, "ok")
        val action = DeviceAction("type_text", "replace", 1, "new")
        assertEquals("unverified", action.observedEffect(before, before, accepted))
        val changed = before.copy(nodes = listOf(before.nodes.single().copy(label = "new")))
        assertEquals("text_visible", action.observedEffect(before, changed, accepted))
        assertEquals("unverified", action.observedEffect(before, changed.copy(packageName = "locked"), accepted))
        assertEquals("rejected", action.observedEffect(before, changed, ActionResult(false, "blocked")))
    }

    @Test fun `cancel current task is separate from correction or end session`() {
        assertTrue(VoiceCommands.isCancelTask("দাঁড়াও।"))
        assertTrue(VoiceCommands.isCancelTask("এই কাজটা বাদ দাও"))
        assertFalse(VoiceCommands.isCancelTask("দাঁড়াও, ব্যাটারি খুঁজে দাও"))
        assertFalse(VoiceCommands.isStop("দাঁড়াও"))
        assertTrue(VoiceCommands.isStop("থামো"))
        val memory = LiveMemory()
        memory.onUserText("previous task")
        memory.onConfirmation("old approval")
        memory.discardTask()
        assertTrue(memory.handoffPrompt().isEmpty())
    }

    @Test fun `scroll amount stays inside allowed range and is never reused as a different action`() {
        val subtle = InstantCommands.match("আরেকটু নিচে নামাও")!!.action
        assertEquals(.15f, subtle.scrollAmount!!, .001f)
        assertNull(subtle.validationError())
        assertEquals(.1f, InstantCommands.match("নিচে স্ক্রল করো এক লাইন")!!.action.scrollAmount!!, .001f)
        assertNull(InstantCommands.match("একটু নিচে গিয়ে কল করো"))
        for (bad in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY, 2f)) assertNotNull(subtle.copy(scrollAmount = bad).validationError())
        assertNotNull(subtle.copy(kind = "home").validationError())
    }
}
