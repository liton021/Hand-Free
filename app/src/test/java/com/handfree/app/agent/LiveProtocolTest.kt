package com.handfree.app.agent

import java.util.Base64
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class LiveProtocolTest {
    @Test fun `setup declares audio speech config tools compression and resumption`() {
        val setup = LiveProtocol.setup(
            model = "models/gemini-4-live",
            systemPrompt = "system rules",
            voice = "Kore",
            contextTokens = 65_000,
            summaryTokens = 8_000,
            resumptionHandle = "handle-1",
        ).getValue("setup").jsonObject
        assertEquals("models/gemini-4-live", setup.getValue("model").jsonPrimitive.content)
        val generation = setup.getValue("generationConfig").jsonObject
        assertEquals("AUDIO", generation.getValue("responseModalities").jsonArray.single().jsonPrimitive.content)
        assertEquals(
            "Kore",
            generation.getValue("speechConfig").jsonObject.getValue("voiceConfig").jsonObject
                .getValue("prebuiltVoiceConfig").jsonObject.getValue("voiceName").jsonPrimitive.content,
        )
        assertEquals(
            "system rules",
            setup.getValue("systemInstruction").jsonObject.getValue("parts").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content,
        )
        val declarations = setup.getValue("tools").jsonArray.single().jsonObject.getValue("functionDeclarations").jsonArray
        assertEquals(listOf("perform_action", "get_screen", "read_browser", "numbered_controls"), declarations.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        assertTrue(declarations.all { it.jsonObject.getValue("behavior").jsonPrimitive.content == "BLOCKING" })
        assertTrue(declarations.all { it.jsonObject.containsKey("parametersJsonSchema") })
        assertFalse(declarations.toString().contains("inspect_screen"))
        val kinds = declarations.first().jsonObject.getValue("parametersJsonSchema").jsonObject
            .getValue("properties").jsonObject.getValue("kind").jsonObject.getValue("enum").jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(DeviceAction.kinds, kinds.toSet())
        assertTrue(kinds.containsAll(listOf("press_enter", "open_url", "insert_text")))
        val compression = setup.getValue("contextWindowCompression").jsonObject
        assertEquals("52000", compression.getValue("triggerTokens").jsonPrimitive.content)
        assertEquals("8000", compression.getValue("slidingWindow").jsonObject.getValue("targetTokens").jsonPrimitive.content)
        assertEquals("handle-1", setup.getValue("sessionResumption").jsonObject.getValue("handle").jsonPrimitive.content)
        assertTrue(setup.getValue("inputAudioTranscription").jsonObject.isEmpty())
        assertTrue(setup.getValue("outputAudioTranscription").jsonObject.isEmpty())
    }

    @Test fun `realtime audio video and tool response messages use documented field names`() {
        val audio = LiveProtocol.realtimeAudio(byteArrayOf(1, 2, 3))["realtimeInput"]!!.jsonObject.getValue("audio").jsonObject
        assertEquals("AQID", audio.getValue("data").jsonPrimitive.content)
        assertEquals("audio/pcm;rate=16000", audio.getValue("mimeType").jsonPrimitive.content)
        assertEquals(true, LiveProtocol.realtimeAudioEnd()["realtimeInput"]!!.jsonObject.getValue("audioStreamEnd").jsonPrimitive.content.toBoolean())

        val video = LiveProtocol.realtimeVideo(byteArrayOf(4, 5, 6))["realtimeInput"]!!.jsonObject.getValue("video").jsonObject
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(4, 5, 6)), video.getValue("data").jsonPrimitive.content)
        assertEquals("image/jpeg", video.getValue("mimeType").jsonPrimitive.content)

        val response = LiveProtocol.toolResponse(listOf(LiveToolResult("call-1", "perform_action", "success=true")))
            .getValue("toolResponse").jsonObject.getValue("functionResponses").jsonArray.single().jsonObject
        assertEquals("call-1", response.getValue("id").jsonPrimitive.content)
        assertEquals("perform_action", response.getValue("name").jsonPrimitive.content)
        assertEquals("success=true", response.getValue("response").jsonObject.getValue("result").jsonPrimitive.content)
        val noId = LiveProtocol.toolResponse(listOf(LiveToolResult("", "get_screen", "done")))
            .getValue("toolResponse").jsonObject.getValue("functionResponses").jsonArray.single().jsonObject
        assertFalse(noId.containsKey("id"))
        assertEquals("get_screen", noId.getValue("name").jsonPrimitive.content)
    }

    @Test fun `parses audio transcriptions interruption usage and voice activity`() {
        val message = LiveProtocol.parse(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"AQIDBA==","mimeType":"audio/pcm;rate=24000"}}]},"inputTranscription":{"text":"হোমে যাও"},"outputTranscription":{"text":"যাচ্ছি"},"interrupted":true,"generationComplete":false,"turnComplete":false},"usageMetadata":{"promptTokenCount":100,"responseTokenCount":25,"totalTokenCount":125},"voiceActivity":{"type":"ACTIVITY_START"}}""",
        )
        assertFalse(message.setupComplete)
        assertEquals(1, message.audio.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), message.audio.single().bytes)
        assertEquals("audio/pcm;rate=24000", message.audio.single().mimeType)
        assertEquals("হোমে যাও", message.inputTranscription)
        assertEquals("যাচ্ছি", message.outputTranscription)
        assertTrue(message.interrupted)
        assertEquals(LiveUsage(100, 25, 125), message.usage)
        assertEquals("ACTIVITY_START", message.voiceActivity)
        val summed = LiveProtocol.parse("""{"usageMetadata":{"promptTokenCount":40,"responseTokenCount":"10"}}""").usage
        assertEquals(LiveUsage(40, 10, 50), summed)
    }

    @Test fun `parses setup complete tool calls cancellation go away and resumption update`() {
        assertTrue(LiveProtocol.parse("""{"setupComplete":{}}""").setupComplete)
        val call = LiveProtocol.parse(
            """{"toolCall":{"functionCalls":[{"id":"c1","name":"perform_action","args":{"kind":"home","description":"ফিরছি"}}]}}""",
        )
        assertEquals("c1", call.toolCalls.single().id)
        assertEquals("perform_action", call.toolCalls.single().name)
        assertEquals("home", call.toolCalls.single().arguments.getValue("kind").jsonPrimitive.content)
        assertEquals(listOf("c1"), LiveProtocol.parse("""{"toolCallCancellation":{"ids":["c1"]}}""").cancelledToolIds)

        val control = LiveProtocol.parse(
            """{"goAway":{"timeLeft":"30s"},"sessionResumptionUpdate":{"newHandle":"h2","resumable":true}}""",
        )
        assertEquals("30s", control.goAwayTimeLeft)
        assertEquals("h2", control.resumptionHandle)
        assertEquals(true, control.resumable)
    }

    @Test fun `accepts PCM variants and reports unsupported or broken audio`() {
        fun parse(data: String, format: String) = LiveProtocol.parse("""{"server_content":{"model_turn":{"parts":[{"inline_data":{"mime_type":"$format","data":"$data"}}]},"turn_complete":true}}""")
        val good = parse("-___AA==", "Audio/PCM; rate=24000; channels=1")
        assertTrue(good.turnComplete)
        assertFalse(good.invalidAudio)
        assertArrayEquals(byteArrayOf(-5,-1,-1,0),good.audio.single().bytes)
        for (bad in listOf(parse("AQID", "audio/pcm"), parse("@@", "audio/pcm"), parse("AQI=", "audio/pcm;rate=16000"), parse("AQI=", "audio/mp3"))) {
            assertTrue(bad.invalidAudio)
            assertTrue(bad.audio.isEmpty())
        }
    }

    @Test fun `provider error text is not echoed and malformed JSON fails`() {
        val error = LiveProtocol.parse("""{"error":{"status":"RESOURCE_EXHAUSTED","message":"secret provider detail"}}""").error
        assertNotNull(error)
        assertTrue(error!!.contains("RESOURCE_EXHAUSTED"))
        assertFalse(error.contains("secret provider detail"))
        assertEquals(429, LiveProtocol.parse("""{"error":{"status":"RESOURCE_EXHAUSTED"}}""").errorCode)
        assertEquals(403, LiveProtocol.parse("""{"error":{"code":403}}""").errorCode)
        assertEquals(503, LiveProtocol.parse("""{"error":{"status":"UNAVAILABLE"}}""").errorCode)
        assertFalse(LiveProtocol.parse("""{"error":{"status":"untrusted-private-text"}}""").error!!.contains("untrusted-private-text"))
        assertTrue(runCatching { LiveProtocol.parse("not json") }.isFailure)
    }

    @Test fun `ongoing interaction survives talker turn boundaries and jpeg is encoded once`() {
        val message = LiveProtocol.parse("""{"serverContent":{"turnComplete":true,"interactionStatus":"IN_PROGRESS"}}""")
        assertTrue(message.turnComplete)
        assertEquals("IN_PROGRESS", message.interactionStatus)
        assertEquals(LiveProtocol.realtimeVideo(byteArrayOf(4, 5, 6)), LiveProtocol.realtimeVideo("BAUG"))
    }
}
