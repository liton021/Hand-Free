package com.handfree.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceApprovalTest {
    @Test fun `only a clear spoken answer approves`() {
        assertEquals(true, VoiceApproval.parse("হ্যাঁ"))
        assertEquals(true, VoiceApproval.parse("Yes, go ahead"))
        assertEquals(false, VoiceApproval.parse("না"))
        assertEquals(false, VoiceApproval.parse("cancel"))
        assertNull(VoiceApproval.parse("মনে হয়"))
        assertNull(VoiceApproval.parse("হয়তো"))
        assertNull(VoiceApproval.parse(""))
    }

    @Test fun `the prompt tells the user what will happen and how to answer`() {
        val prompt = VoiceApproval.prompt("অ্যাপ: Messages\nপাঠান")
        assertTrue(prompt.contains("Messages"))
        assertTrue(prompt.contains(VoiceApproval.TAIL))
        assertFalse(prompt.length > 1_700)
        assertTrue(VoiceApproval.prompt("x".repeat(5_000)).length < 1_700)
    }
}
