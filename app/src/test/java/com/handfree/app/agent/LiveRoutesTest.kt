package com.handfree.app.agent

import com.handfree.app.data.*
import org.junit.Assert.*
import org.junit.Test

class LiveRoutesTest {
    private val custom = LiveRoute("https://example.invalid/prefix/v1beta", "fixture-second", authorized = true, tested = true)
    private val profile = AppSettings(voiceEngine = VoiceEngine.GeminiLive, liveRoutes = listOf(custom), liveKey = "fixture-first")

    @Test fun `only approved encrypted endpoints with independent keys`() {
        assertTrue(custom.url.startsWith("wss://example.invalid/prefix/ws/"))
        assertEquals("wss://example.invalid/path", LiveRoute.canonical("wss://example.invalid/path"))
        for (bad in listOf("ws://host", "https://user@host", "https://host/?k=v", "https://host/chat/completions", "http://host", "https://host/%0a", "https://host/#other")) {
            assertNotNull(custom.copy(endpoint = bad).error())
        }
        assertFalse(profile.copy(liveRoutes = listOf(custom.copy(authorized = false))).configured)
        assertFalse(profile.copy(liveRoutes = listOf(custom.copy(tested = false))).configured)
        assertFalse(LiveRouter(listOf(profile.routes().first(), custom.copy(tested = false))).next(1L))
        assertFalse(profile.copy(liveRoutes = listOf(custom.copy(key = ""))).configured)
        assertTrue(profile.copy(customFirst = true, liveKey = "").configured)
        assertEquals(custom, profile.copy(customFirst = true).routes().first())
        assertFalse(custom.toString().contains("fixture-second"))
    }

    @Test fun `priority and cooldown avoid immediate failover loops`() {
        val router = LiveRouter(profile.routes())
        assertEquals("fixture-first", router.current.key)
        assertTrue(router.next(10, 90))
        assertEquals("fixture-second", router.current.key)
        assertFalse(router.current.handoff || router.current.frames)
        assertFalse(router.next(20))
        assertTrue(router.next(90010))
        assertEquals(GOOGLE_LIVE, router.current.url)
        assertEquals(127L, LiveTransport.retrySeconds("127"))
    }
}
