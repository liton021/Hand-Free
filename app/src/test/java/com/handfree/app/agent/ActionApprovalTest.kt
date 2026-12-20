package com.handfree.app.agent

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ActionApprovalTest {
    private val action = DeviceAction("tap", "Send message", 1)
    private val screen = ScreenSnapshot("chat.app", listOf(ScreenNode(1, "Send", clickable = true)), windowId = 1)

    @Test fun `approval works once and only for the exact action`() = runTest {
        val wrong = ActionApproval.request(action, screen, { 0L }) { true }!!
        assertFalse(wrong.consume(action.copy(description = "Send different text"), screen))
        assertFalse(wrong.consume(action, screen))

        val approval = ActionApproval.request(action, screen, { 0L }) { true }!!
        assertTrue(approval.consume(action, screen))
        assertFalse(approval.consume(action, screen))
    }

    @Test fun `window and local nodes beyond model budget are checked`() = runTest {
        val original = screen.copy(localNodes = screen.nodes + ScreenNode(2, "Draft text"))
        val changed = original.copy(localNodes = screen.nodes + ScreenNode(2, "Different draft"))
        assertEquals(original.nodes, changed.nodes)
        val approval = ActionApproval.request(action, original, { 0L }) { true }!!
        assertFalse(approval.consume(action, changed))
        val otherWindow = ActionApproval.request(action, screen, { 0L }) { true }!!
        assertFalse(otherWindow.consume(action, screen.copy(windowId = 2)))
        assertNull(ActionApproval.request(action, screen.copy(treeComplete = false), { 0L }) { true })
    }

    @Test fun `decline silence and dispatch after deadline fail closed`() = runTest {
        assertNull(ActionApproval.request(action, screen, { 0L }) { false })
        assertNull(ActionApproval.request(action, screen, { 0L }) { awaitCancellation() })
        var now = 0L
        val approval = ActionApproval.request(action, screen, { now }) { true }!!
        now = ActionApproval.TIMEOUT_MILLIS
        assertFalse(approval.consume(action, screen))
    }
}
