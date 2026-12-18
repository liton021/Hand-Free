package com.handfree.app.agent

import com.handfree.app.data.ApiProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient

class HttpAgentModel(
    private val endpoint: String,
    private val model: String,
    private val apiKey: String,
    client: OkHttpClient = ProviderHttp.defaultClient(),
    private val toolsEnabled: Boolean = true,
) : AgentModel {
    private val http = ProviderHttp(client)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    override suspend fun next(messages: List<ChatMessage>): ChatMessage {
        val body = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "model" to JsonPrimitive(model),
            "messages" to JsonArray(messages.map { message ->
                val fields = json.encodeToJsonElement(message).jsonObject.toMutableMap()
                message.image?.let { image ->
                    fields["content"] = JsonArray(listOf(
                        JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(message.content.orEmpty()))),
                        JsonObject(mapOf("type" to JsonPrimitive("image_url"), "image_url" to JsonObject(mapOf("url" to JsonPrimitive("data:${image.mimeType};base64,${image.base64}"))))),
                    ))
                }
                JsonObject(fields)
            }),
        )
        if (toolsEnabled) {
            body["tools"] = TOOLS
            body["tool_choice"] = JsonPrimitive("auto")
            body["parallel_tool_calls"] = JsonPrimitive(false)
        }
        val text = http.post(endpoint.trimEnd('/') + "/chat/completions", ApiProvider.OpenAiCompatible, apiKey, JsonObject(body)).bytes.toString(Charsets.UTF_8)
        try {
            val message = json.parseToJsonElement(text).jsonObject["choices"]
                ?.jsonArray?.firstOrNull()?.jsonObject?.get("message") ?: throw IllegalArgumentException("Missing message")
            return json.decodeFromJsonElement(ChatMessage.serializer(), message).also {
                require(it.role == "assistant")
                require(it.toolCalls.orEmpty().size <= 8)
                require(it.toolCalls.orEmpty().all { call -> call.id.isNotBlank() })
                require(it.toolCalls.orEmpty().map { call -> call.id }.distinct().size == it.toolCalls.orEmpty().size)
            }
        } catch (_: IllegalArgumentException) {
            throw ProviderException("AI-এর উত্তরটি tool calling format-এ নেই। অন্য model বা endpoint বেছে নিন।")
        }
    }

    companion object {
        val TOOLS: JsonArray = Json.parseToJsonElement("""
            [{"type":"function","function":{
              "name":"perform_action",
              "description":"Perform one Android action using the latest screen. Wait for the result before the next action.",
              "parameters":{
                "type":"object",
                "properties":{
                  "kind":{"type":"string","enum":["tap","tap_point","long_press","type_text","scroll","swipe","back","home","recents","notifications","launch_app","wait"]},
                  "description":{"type":"string","description":"Briefly describe this step to the user, preferably in Bengali."},
                  "node_id":{"type":"integer","description":"ID from the latest observation; required for tap, long_press and type_text."},
                  "text":{"type":"string","description":"Replacement text for type_text. No passwords or submit/newline characters."},
                  "direction":{"type":"string","enum":["up","down","left","right"],"description":"For scroll: the direction of content to reveal."},
                  "package_name":{"type":"string","description":"For launch_app: exact package from the launchable-app list."},
                  "start_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "start_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "x":{"type":"number","minimum":0.01,"maximum":0.99,"description":"For tap_point only: normalized full-screen x; requires a fresh inspect_screen result and user confirmation."},
                  "y":{"type":"number","minimum":0.01,"maximum":0.99,"description":"For tap_point only: normalized full-screen y."},
                  "sensitive":{"type":"boolean","description":"True for sending, calling, paying, buying, posting, deleting or changing security settings."}
                },
                "required":["kind","description"],
                "additionalProperties":false
              }
            }},{"type":"function","function":{
              "name":"inspect_screen",
              "description":"Look at the current screenshot to answer a specific visual question. Uses your own image input or a separate vision helper. Call when the UI tree is insufficient, never guess a visual target.",
              "parameters":{"type":"object","properties":{"question":{"type":"string","description":"What exactly should be read, located or described in this screen?"}},"required":["question"],"additionalProperties":false}
            }}]
        """).jsonArray
    }
}
