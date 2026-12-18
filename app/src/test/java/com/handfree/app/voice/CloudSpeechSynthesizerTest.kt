package com.handfree.app.voice

import com.handfree.app.data.ApiProvider
import com.handfree.app.data.ModelConnection
import com.handfree.app.data.ModelRole
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CloudSpeechSynthesizerTest {
    private val server = MockWebServer()
    @Before fun start() { server.start() }
    @After fun stop() { server.shutdown() }

    @Test fun `Google speech requests an audio model and converts PCM to playable WAV`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"AQIDBA=="}}]}}]}"""))
        val connection = ModelConnection.defaults(ModelRole.Speech).copy(endpoint = server.url("/v1beta").toString(), apiKey = "google-speech-key")
        val audio = CloudSpeechSynthesizer(connection, "Kore").synthesize("আমি প্রস্তুত")
        assertEquals(48, audio.bytes.size)
        assertTrue(CloudSpeechSynthesizer.isWav(audio.bytes))
        assertEquals(24000, ByteBuffer.wrap(audio.bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        val request = server.takeRequest()
        assertEquals("google-speech-key", request.getHeader("x-goog-api-key"))
        assertTrue(request.path!!.endsWith(":generateContent"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val config = body.getValue("generationConfig").jsonObject
        assertEquals("AUDIO", config.getValue("responseModalities").jsonArray.single().jsonPrimitive.content)
        assertEquals("Kore", config.getValue("speechConfig").jsonObject.getValue("voiceConfig").jsonObject.getValue("prebuiltVoiceConfig").jsonObject.getValue("voiceName").jsonPrimitive.content)
    }

    @Test fun `OpenAI-compatible speech uses its own key voice and audio endpoint`() = runBlocking {
        val wav = CloudSpeechSynthesizer.normalizeAudio(byteArrayOf(1, 2, 3, 4), "audio/L16;rate=24000").bytes
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(okio.Buffer().write(wav)))
        val connection = ModelConnection.defaults(ModelRole.Speech, ApiProvider.OpenAiCompatible).copy(endpoint = server.url("/v1").toString(), apiKey = "speech-only-key")
        val audio = CloudSpeechSynthesizer(connection, "coral").synthesize("Hello")
        assertArrayEquals(wav, audio.bytes)
        val request = server.takeRequest()
        assertEquals("/v1/audio/speech", request.path)
        assertEquals("Bearer speech-only-key", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("coral", body.getValue("voice").jsonPrimitive.content)
        assertEquals("wav", body.getValue("response_format").jsonPrimitive.content)
    }

    @Test fun `existing WAV audio is not wrapped a second time`() {
        val wav = CloudSpeechSynthesizer.normalizeAudio(byteArrayOf(0, 0), "audio/L16;rate=16000").bytes
        assertSame(wav, CloudSpeechSynthesizer.normalizeAudio(wav, "audio/wav").bytes)
    }

    @Test fun `invalid PCM is rejected before playback`() {
        assertTrue(runCatching { CloudSpeechSynthesizer.normalizeAudio(byteArrayOf(1), "audio/L16;rate=24000") }.isFailure)
        assertTrue(runCatching { CloudSpeechSynthesizer.normalizeAudio(byteArrayOf(1, 2), "audio/L16;rate=999999") }.isFailure)
    }
}
