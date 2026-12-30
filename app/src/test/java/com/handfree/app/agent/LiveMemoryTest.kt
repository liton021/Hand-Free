package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class LiveMemoryTest {
    @Test fun `handoff brief preserves goal screen steps and recent conversation`() {
        val memory = LiveMemory()
        assertTrue(memory.handoffPrompt().isEmpty())
        memory.onUserText("YouTube খুলে রবীন্দ্রসংগীত চালাও")
        memory.onScreen(ScreenSnapshot("com.google.android.youtube", emptyList()))
        memory.onAction("YouTube খোলা", "অ্যাপ খুলেছে")
        memory.onAssistantText("রবীন্দ্রসংগীত খুঁজছি")
        memory.onConfirmation("সার্চ বাটনে চাপব")
        val brief = memory.handoffPrompt()
        assertTrue(brief.contains("Live session continuity brief"))
        assertTrue(brief.contains("YouTube খুলে রবীন্দ্রসংগীত চালাও"))
        assertTrue(brief.contains("com.google.android.youtube"))
        assertTrue(brief.contains("YouTube খোলা → অ্যাপ খুলেছে"))
        assertTrue(brief.contains("রবীন্দ্রসংগীত খুঁজছি"))
        assertTrue(brief.contains("সার্চ বাটনে চাপব"))
        assertTrue(brief.contains("Wait for a new spoken instruction"))
        assertTrue(brief.contains("Never replay a tool call"))
        assertTrue(brief.contains("Expired prompt"))
    }

    @Test fun `handoff brief stays bounded after many actions and long text`() {
        val memory = LiveMemory(maxSummaryChars = 900)
        memory.onUserText("খুব লম্বা নির্দেশ ".repeat(100))
        repeat(30) { memory.onAction("ধাপ $it " + "কাজ ".repeat(80), "ফলাফল ".repeat(80)) }
        repeat(20) { memory.onAssistantText("উত্তর $it " + "কথা ".repeat(80)) }
        val brief = memory.handoffPrompt()
        assertTrue(brief.length <= 900)
        assertTrue(brief.isNotBlank())
    }

    @Test fun `short lived sockets and premature drains cannot loop even across setup and route changes`() {
        val retries = LiveRetryBudget()
        assertEquals(1_000L, retries.nextDelay(0, false))
        assertEquals(3_000L, retries.nextDelay(11_000, false))
        assertEquals(7_000L, retries.nextDelay(61_000, true))
        assertNull(retries.nextDelay(120_000, false))
        assertNull(retries.nextDelay(0, true))
        retries.reset()
        assertEquals(1_000L, retries.nextDelay(0, false))
    }

    @Test fun `normal long sessions renew promptly and restore the retry budget`() {
        val retries = LiveRetryBudget()
        repeat(3) { retries.nextDelay(15_000, false) }
        assertEquals(0L, retries.nextDelay(57 * 60_000L, true))
        assertEquals(0, retries.attempts)
        assertEquals(1_000L, retries.nextDelay(0, false))
        assertEquals(1_000L, retries.nextDelay(15 * 60_000L, false))
        assertEquals(3_000L, retries.nextDelay(60_000L, false))
    }

    @Test fun `close codes separate fatal errors from recoverable disconnects and inactivity`() {
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(1007, "invalid argument"))
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(1008, "invalid API key"))
        assertEquals(LiveCloseDisposition.ReconnectFresh, LiveRotationPolicy.classifyClose(1008, "Session closed due to client inactivity."))
        assertEquals(LiveCloseDisposition.Recoverable, LiveRotationPolicy.classifyClose(1006, "network lost"))
        assertEquals(LiveCloseDisposition.Recoverable, LiveRotationPolicy.classifyClose(1011, "internal error"))
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(4000, "unknown"))
    }
}
