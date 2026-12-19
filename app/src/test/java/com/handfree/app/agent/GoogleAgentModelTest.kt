package com.handfree.app.agent

import com.handfree.app.data.ModelConnection
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GoogleAgentModelTest {
    private val server = MockWebServer()
    @Before fun start() { server.start() }
    @After fun stop() { server.shutdown() }
    private fun model(tools: Boolean = true) = GoogleAgentModel(ModelConnection(endpoint = server.url("/v1beta").toString(), model = "gemini-test", apiKey = "google-test-key"), toolsEnabled = tools)

    @Test fun `uses native auth tools and inline image parts`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"text":"বাটন আছে"}]}}]}"""))
        assertEquals("বাটন আছে", model().next(listOf(ChatMessage("system", "system rules"),
            ChatMessage("user", "কী আছে?", image = ScreenImage("ZmFrZQ==", width = 20, height = 30)))).content)
        val request = server.takeRequest()
        assertEquals("/v1beta/models/gemini-test:generateContent", request.path)
        assertEquals("google-test-key", request.getHeader("x-goog-api-key"))
        assertNull(request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val parts = body.getValue("contents").jsonArray.single().jsonObject.getValue("parts").jsonArray
        assertEquals("ZmFrZQ==", parts.last().jsonObject.getValue("inlineData").jsonObject.getValue("data").jsonPrimitive.content)
        assertEquals(2, body.getValue("tools").jsonArray.single().jsonObject.getValue("functionDeclarations").jsonArray.size)
        assertTrue(body.toString().contains("parametersJsonSchema"))
        assertFalse(body.toString().contains("google-test-key"))
    }

    @Test fun `streamed Gemini turn previews text and exposes action only after stop`() = runBlocking {
        val arguments = """{"kind":"home","description":"হোমে ফিরছি"}"""
        val pieces = listOf(
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"একটু"}]},"finishReason":null}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"g-stream","name":"perform_action","args":$arguments}}]},"finishReason":null}]}""",
            """{"candidates":[{"content":{"role":"model","parts":[]},"finishReason":"STOP"}]}""",
        )
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody(pieces.joinToString("") { "data: $it\n\n" }))
        val deltas = mutableListOf<String>()
        val messages = listOf(ChatMessage("user", "হোমে যাও"))
        val response = model().streamNext(messages) { deltas += it }
        assertEquals(listOf("একটু"), deltas)
        assertEquals("একটু", response.content)
        assertEquals("g-stream", response.toolCalls!!.single().id)
        assertEquals("perform_action", response.toolCalls!!.single().function.name)
        val request = server.takeRequest()
        assertEquals("/v1beta/models/gemini-test:streamGenerateContent?alt=sse", request.path)
    }

    @Test fun `incomplete Gemini stream fails before any action can be returned`() = runBlocking {
        val arguments = """{"kind":"home","description":"ফিরছি"}"""
        val first = """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"g-cut","name":"perform_action","args":$arguments}}]},"finishReason":null}]}"""
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: $first\n\n"))
        assertTrue(runCatching {
            model().streamNext(listOf(ChatMessage("user", "হোমে যাও")), {})
        }.exceptionOrNull() is ProviderException)
    }

    @Test fun `streaming unsupported falls back to a regular Gemini request`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"text":"ঠিক আছে"}]},"finishReason":"STOP"}]}"""))
        val model = model()
        val messages = listOf(ChatMessage("user", "হ্যালো"))
        assertEquals("ঠিক আছে", model.streamNext(messages, {}).content)
        assertEquals("/v1beta/models/gemini-test:streamGenerateContent?alt=sse", server.takeRequest().path)
        assertEquals("/v1beta/models/gemini-test:generateContent", server.takeRequest().path)
    }

    @Test fun `preserves thought signatures and matches native function results`() = runBlocking {
        val originalParts = """[{"thought":true,"text":"private reasoning","thoughtSignature":"opaque-one"},{"thoughtSignature":"opaque-two","functionCall":{"id":"g-call","name":"perform_action","args":{"kind":"home","description":"ফিরছি"}}}]"""
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":$originalParts}}]}"""))
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"text":"হয়েছে"}]}}]}"""))
        val model = model()
        val history = listOf(ChatMessage("system", "rules"), ChatMessage("user", "হোমে যাও"))
        val reply = model.next(history)
        assertNull(reply.content)
        assertEquals("g-call", reply.toolCalls!!.single().id)
        model.next(history + reply + ChatMessage("tool", "success=true", toolCallId = "g-call") + ChatMessage("user", "fresh screen"))
        server.takeRequest()
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val contents = body.getValue("contents").jsonArray
        assertEquals(Json.parseToJsonElement(originalParts), contents[1].jsonObject.getValue("parts"))
        val userParts = contents.last().jsonObject.getValue("parts").jsonArray
        val result = userParts.first().jsonObject.getValue("functionResponse").jsonObject
        assertEquals("g-call", result.getValue("id").jsonPrimitive.content)
        assertEquals("perform_action", result.getValue("name").jsonPrimitive.content)
        assertEquals("fresh screen", userParts.last().jsonObject.getValue("text").jsonPrimitive.content)
    }

    @Test fun `vision helper requests cannot call Android tools`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"text":"description"}]}}]}"""))
        model(false).next(listOf(ChatMessage("user", "Describe")))
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse(body.containsKey("tools"))
        assertFalse(body.containsKey("toolConfig"))
    }

    @Test fun `blocked or empty Gemini answers produce a readable error`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertTrue(runCatching { model().next(listOf(ChatMessage("user", "test"))) }.exceptionOrNull() is ProviderException)
    }
}
