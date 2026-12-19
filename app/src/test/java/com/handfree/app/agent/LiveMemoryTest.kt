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
        assertTrue(brief.contains("without asking the user to repeat"))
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

    @Test fun `rotation policy triggers at eighty percent and only rotates before exhaustion`() {
        assertTrue(LiveRotationPolicy.shouldRotate(52_000, 65_000))
        assertFalse(LiveRotationPolicy.shouldRotate(51_999, 65_000))
        assertFalse(LiveRotationPolicy.shouldRotate(0, 65_000))
        assertFalse(LiveRotationPolicy.shouldRotate(100, 0))
    }

    @Test fun `close codes separate fatal errors from recoverable disconnects and inactivity`() {
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(1007, "invalid argument"))
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(1008, "invalid API key"))
        assertEquals(LiveCloseDisposition.ReconnectFresh, LiveRotationPolicy.classifyClose(1008, "Session closed due to client inactivity."))
        assertEquals(LiveCloseDisposition.Recoverable, LiveRotationPolicy.classifyClose(1006, "network lost"))
        assertEquals(LiveCloseDisposition.Recoverable, LiveRotationPolicy.classifyClose(1011, "internal error"))
        assertEquals(LiveCloseDisposition.Fatal, LiveRotationPolicy.classifyClose(4000, "unknown"))
        assertEquals(120L, LiveRotationPolicy.retryDelayMillis(0))
        assertTrue(LiveRotationPolicy.retryDelayMillis(4) >= LiveRotationPolicy.retryDelayMillis(1))
    }
}
