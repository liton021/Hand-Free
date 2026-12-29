package com.handfree.app.data

import org.junit.Assert.*
import org.junit.Test

class AppSettingsTest {
    @Test fun `live uses only its own Google profile even with an invalid Classic setup`() {
        val settings = AppSettings(voiceEngine = VoiceEngine.GeminiLive, liveKey = "fake-live", liveVoice = "Kore",
            agent = ModelConnection(provider = ApiProvider.OpenAiCompatible, endpoint = "", model = "", apiKey = "fake-classic"),
            vision = ModelConnection(endpoint = "", model = ""))
        assertTrue(settings.live)
        assertTrue(settings.configured)
        assertEquals("fake-live", settings.googleLiveKey)
        assertEquals("gemini-4-live", settings.liveModel)
        assertFalse(settings.liveSpeakReplies)
        assertFalse(settings.copy(liveKey = null).configured)
        assertFalse(settings.copy(liveKey = "").configured)
        assertFalse(settings.copy(voiceEngine = VoiceEngine.Classic).configured)
        val migrated = settings.copy(liveKey = null, agent = ModelConnection(apiKey = "old-google"))
        assertEquals("old-google", migrated.googleLiveKey)
        assertFalse(migrated.copy(liveKey = "").configured)
    }
    @Test fun `accepts HTTPS Google and compatible provider URLs`() {
        assertNull(ModelConnection.endpointError(ModelConnection.GOOGLE_ENDPOINT))
        assertNull(ModelConnection.endpointError("https://gateway.example.com:8443/openai/v1/"))
    }

    @Test fun `rejects credentials query strings and cleartext`() {
        listOf("http://example.com/v1", "https://user:secret@example.com", "https://example.com?key=secret", "https://example.com/#fragment", "not a URL").forEach {
            assertNotNull(it, ModelConnection.endpointError(it))
        }
    }

    @Test fun `new installations default to three Google roles sharing one key`() {
        val defaults = AppSettings()
        assertFalse(defaults.configured)
        assertTrue(ModelRole.entries.all { defaults.connection(it).provider == ApiProvider.Google })
        val ready = defaults.copy(agent = defaults.agent.copy(apiKey = "test-key"))
        assertTrue(ready.configurationError(), ready.configured)
        assertEquals("test-key", ready.resolved(ModelRole.Speech).apiKey)
        assertFalse(ready.usesVisionHelper)
        assertEquals(SpeechMode.Cloud, ready.speechMode)
    }

    @Test fun `a text-only agent automatically uses the vision helper`() {
        val defaults = AppSettings()
        val settings = defaults.copy(agent = defaults.agent.copy(apiKey = "test-key", supportsVision = false))
        assertTrue(settings.usesVisionHelper)
        assertTrue(settings.configured)
        assertFalse(settings.copy(visionMode = VisionMode.Off).usesVisionHelper)
        assertTrue(settings.copy(agent = settings.agent.copy(supportsVision = true), visionMode = VisionMode.Separate).usesVisionHelper)
    }

    @Test fun `all roles accept independent providers and keys`() {
        val settings = AppSettings(
            agent = ModelConnection.defaults(ModelRole.Agent).copy(apiKey = "agent-only", supportsVision = false),
            vision = ModelConnection.defaults(ModelRole.Vision, ApiProvider.OpenAiCompatible).copy(apiKey = "vision-only", useAgentKey = false),
            speech = ModelConnection.defaults(ModelRole.Speech).copy(apiKey = "speech-only", useAgentKey = false),
        )
        assertTrue(settings.configurationError(), settings.configured)
        assertEquals("agent-only", settings.resolved(ModelRole.Agent).apiKey)
        assertEquals("vision-only", settings.resolved(ModelRole.Vision).apiKey)
        assertEquals("speech-only", settings.resolved(ModelRole.Speech).apiKey)
    }

    @Test fun `sharing never sends the agent key to a different provider or endpoint`() {
        val settings = AppSettings(agent = ModelConnection(apiKey = "agent-secret"),
            speech = ModelConnection.defaults(ModelRole.Speech).copy(endpoint = "https://other.example.com/v1beta", useAgentKey = true))
        assertFalse(settings.canShareAgentKey(settings.speech))
        assertFalse(settings.configured)
        assertTrue(runCatching { settings.resolved(ModelRole.Speech) }.isFailure)
        assertFalse(settings.copy(speech = settings.speech.copy(provider = ApiProvider.OpenAiCompatible, endpoint = settings.agent.endpoint)).configured)
    }

    @Test fun `unused helper and device TTS do not require cloud keys`() {
        val settings = AppSettings(agent = ModelConnection(apiKey = "agent-key"),
            speechMode = SpeechMode.Device, speech = ModelConnection.defaults(ModelRole.Speech).copy(apiKey = "", useAgentKey = false),
            vision = ModelConnection.defaults(ModelRole.Vision).copy(apiKey = "", useAgentKey = false))
        assertTrue(settings.configured)
        assertFalse(settings.copy(agent = settings.agent.copy(supportsVision = false)).configured)
    }

    @Test fun `quiet replies are the default and do not require a speech key`() {
        val settings = AppSettings(
            agent = ModelConnection(apiKey = "agent-key"),
            speech = ModelConnection.defaults(ModelRole.Speech).copy(apiKey = "", useAgentKey = false),
        )
        assertFalse(settings.speakReplies)
        assertTrue(settings.configured)
        assertFalse(settings.copy(speakReplies = true).configured)
        assertTrue(settings.copy(speakReplies = true, speechMode = SpeechMode.Device).configured)
    }

    @Test fun `Live voice validates Google-only settings and skips classic speech and vision roles`() {
        val settings = AppSettings(
            agent = ModelConnection(apiKey = "agent-key"),
            speech = ModelConnection.defaults(ModelRole.Speech).copy(apiKey = "", useAgentKey = false),
            vision = ModelConnection.defaults(ModelRole.Vision).copy(apiKey = "", useAgentKey = false),
            voiceEngine = VoiceEngine.GeminiLive,
        )
        assertTrue(settings.configurationError(), settings.configured)
        assertFalse(settings.copy(agent = settings.agent.copy(
            provider = ApiProvider.OpenAiCompatible,
            endpoint = ModelConnection.OPENAI_ENDPOINT,
        )).configured)
        assertFalse(settings.copy(agent = settings.agent.copy(endpoint = "https://proxy.example.com/v1beta")).configured)
        assertFalse(settings.copy(liveModel = "bad model").configured)
        assertFalse(settings.copy(liveContextTokens = 1000).configured)
        assertFalse(settings.copy(voice = " ").configured)
        assertTrue(settings.copy(liveContextTokens = 128_000, liveSummaryTokens = 16_000).configured)
    }
}
