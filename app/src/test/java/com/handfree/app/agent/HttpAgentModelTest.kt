package com.handfree.app.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HttpAgentModelTest {
    private val server = MockWebServer()
    @Before fun start() { server.start() }
    @After fun stop() { server.shutdown() }
    private fun model() = HttpAgentModel(server.url("/v1").toString(), "tool-model", "test-only-key")

    @Test fun `sends the actual tool calling protocol and parses the response`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"perform_action","arguments":"{\"kind\":\"home\",\"description\":\"ফিরছি\"}"}}]}}]}"""))
        val response = model().next(listOf(ChatMessage("user", "হোমে যাও")))
        assertEquals("c1", response.toolCalls!!.single().id)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer test-only-key", request.getHeader("Authorization"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("false", body["parallel_tool_calls"]!!.jsonPrimitive.content)
        assertEquals("perform_action", body["tools"]!!.jsonArray.first().jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("inspect_screen", body["tools"]!!.jsonArray.last().jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun `streamed action is assembled and returned only after a complete provider turn`() = runBlocking {
        val firstArgs = Json.encodeToString("""{"kind":"home","desc""")
        val restArgs = Json.encodeToString("""ription":"হোমে ফিরছি"}""")
        val body = listOf(
            """data: {"choices":[{"delta":{"content":"একটু "},"finish_reason":null}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c-stream","type":"function","function":{"name":"perform_action","arguments":$firstArgs}}]},"finish_reason":null}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":$restArgs}}]},"finish_reason":null}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            "data: [DONE]",
        ).joinToString("\n\n", postfix = "\n\n")
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
        val deltas = mutableListOf<String>()
        val response = model().streamNext(listOf(ChatMessage("user", "হোমে যাও"))) { deltas += it }
        assertEquals(listOf("একটু "), deltas)
        assertEquals("একটু ", response.content)
        val call = response.toolCalls!!.single()
        assertEquals("c-stream", call.id)
        assertEquals("home", Json.parseToJsonElement(call.function.arguments).jsonObject["kind"]!!.jsonPrimitive.content)
        val request = server.takeRequest()
        assertEquals("true", Json.parseToJsonElement(request.body.readUtf8()).jsonObject["stream"]!!.jsonPrimitive.content)
    }

    @Test fun `stream without a finish reason is rejected`() = runBlocking {
        val arguments = Json.encodeToString("""{"kind":"home","description":"হোমে ফিরছি"}""")
        val body = """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c-cut","function":{"name":"perform_action","arguments":$arguments}}]},"finish_reason":null}]}""" +
            "\n\ndata: [DONE]\n\n"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
        assertTrue(runCatching {
            model().streamNext(listOf(ChatMessage("user", "হোমে যাও")), {})
        }.exceptionOrNull() is ProviderException)
    }

    @Test fun `streaming unsupported falls back to a regular chat completion`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"ঠিক আছে"},"finish_reason":"stop"}]}"""))
        val response = model().streamNext(listOf(ChatMessage("user", "হ্যালো")), {})
        assertEquals("ঠিক আছে", response.content)
        assertEquals("true", Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["stream"]!!.jsonPrimitive.content)
        val retry = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertFalse(retry.containsKey("stream"))
    }

    @Test fun `vision inputs use image_url content without leaking internal fields`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"a search button"}}]}"""))
        val model = HttpAgentModel(server.url("/v1").toString(), "vision-model", "vision-test-key", toolsEnabled = false)
        model.next(listOf(ChatMessage("user", "What is here?", image = ScreenImage("ZmFrZQ==", width = 20, height = 30))))
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val content = body["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonArray
        assertEquals("data:image/png;base64,ZmFrZQ==", content.last().jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("tools"))
        assertFalse(body.toString().contains("providerParts"))
    }

    @Test fun `provider error bodies and keys are never echoed to the user`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("secret provider detail: test-only-key"))
        val error = runCatching { model().next(listOf(ChatMessage("user", "hello"))) }.exceptionOrNull()
        assertTrue(error is ProviderException)
        assertFalse(error!!.message!!.contains("test-only-key"))
        assertFalse(error.message!!.contains("secret provider detail"))
    }

    @Test fun `redirects do not forward requests to another endpoint`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/elsewhere")))
        assertTrue(runCatching { model().next(listOf(ChatMessage("user", "hello"))) }.exceptionOrNull() is ProviderException)
        assertEquals(1, server.requestCount)
    }

    @Test fun `malformed provider response has an actionable error`() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"unexpected\":true}"))
        assertTrue(runCatching { model().next(listOf(ChatMessage("user", "hello"))) }.exceptionOrNull() is ProviderException)
    }
}
