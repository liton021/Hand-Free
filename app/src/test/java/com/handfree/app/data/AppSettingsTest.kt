package com.handfree.app.data

import com.handfree.app.agent.routes
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AppSettingsTest {
    @Test fun liveVoiceIsAudibleByDefault() {
        val defaults = AppSettings()
        assertTrue(defaults.liveSpeakReplies)
        assertFalse(defaults.liveWakeWord || defaults.keepLiveAfterWake)
        assertFalse(defaults.configured)
        assertEquals("gemini-4-live", defaults.liveModel)
        assertEquals("Kore", defaults.liveVoice)
        val live = defaults.copy(liveKey = "fixture-key")
        assertTrue(live.configured)
        assertFalse(live.toString().contains("fixture-key"))
        assertFalse(live.copy(liveKey = "bad key").configured)
        assertFalse(live.copy(liveVoice = " ").configured)
        assertFalse(live.copy(liveModel = "bad model").configured)
        assertFalse(live.copy(liveContextTokens = 1000).configured)
    }

    @Test fun migrationKeepsOnlyLiveAndAsksAgainBeforeConnecting() {
        val profile = migrateLiveSettings("""{"voiceEngine":"Classic","disclosureAccepted":true,"liveSpeakReplies":false,
            "liveKey":"fixture-live","liveVoice":"Kore","customFirst":true,"voiceOnly":true,"liveScreenFrames":false,
            "liveRoutes":[{"endpoint":"https://relay.invalid","key":"fixture-backup","tested":true,"authorized":true}],
            "agent":{"apiKey":"old-agent"},"speech":{"apiKey":"old-speech"},"vision":{"apiKey":"old-vision"}}""")
        assertTrue(profile.configured && profile.liveSpeakReplies && profile.voiceOnly)
        assertFalse(profile.liveScreenFrames || profile.disclosureAccepted)
        assertEquals(listOf("fixture-backup", "fixture-live"), profile.routes().map { it.key })
        val stored = Json.encodeToString(profile)
        assertFalse(stored.contains("old-") || stored.contains("Classic"))
    }

    @Test fun legacyGoogleReuseNeverResurrectsAnExplicitlyClearedKeyOrReusesOtherKeys() {
        val old = """{"agent":{"provider":"Google","endpoint":"https://generativelanguage.googleapis.com/v1beta","apiKey":"fixture-google"},"liveKey":null,"liveVoice":null}"""
        assertEquals("fixture-google", migrateLiveSettings(old).liveKey)
        assertEquals("", migrateLiveSettings(old.replace("null", "\"\"")).liveKey)
        assertEquals("", migrateLiveSettings(old.replace("Google", "OpenAiCompatible")).liveKey)
        assertEquals("", migrateLiveSettings(old.replace("generativelanguage.googleapis.com", "other.invalid")).liveKey)
    }

    @Test fun routeAndSharingChangesRevokeConsent() {
        val original = AppSettings(liveKey = "fixture", disclosureAccepted = true)
        assertTrue(original.copy(liveSpeakReplies = false).sameSharingAs(original))
        assertFalse(original.copy(allowMedia = true).sameSharingAs(original))
        assertFalse(original.copy(voiceOnly = true).sameSharingAs(original))
        assertFalse(original.copy(liveScreenFrames = false).sameSharingAs(original))
        val wake = original.copy(liveWakeWord = true)
        assertFalse(wake.copy(keepLiveAfterWake = true).sameSharingAs(wake))
        assertFalse(original.copy(liveKey = "fixture-second").sameSharingAs(original))
    }
}
