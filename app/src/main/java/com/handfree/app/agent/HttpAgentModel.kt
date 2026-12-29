package com.handfree.app.agent

import com.handfree.app.data.ApiProvider
import java.util.TreeMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient

class HttpAgentModel(
    private val endpoint: String,
    private val model: String,
    private val apiKey: String,
    client: OkHttpClient = ProviderHttp.defaultClient(),
    private val toolsEnabled: Boolean = true,
) : StreamingAgentModel {
    private val http = ProviderHttp(client)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val url = endpoint.trimEnd('/') + "/chat/completions"
    private var streamingSupported = true

    override suspend fun next(messages: List<ChatMessage>): ChatMessage = parseReply(
        http.post(url, ApiProvider.OpenAiCompatible, apiKey, requestBody(messages, streaming = false)),
    )

    override suspend fun streamNext(messages: List<ChatMessage>, onText: (String) -> Unit): ChatMessage {
        if (!streamingSupported) return next(messages)
        val text = StringBuilder()
        val tools = TreeMap<Int, PartialTool>()
        var finishReason: String? = null
        val regularReply = try {
            http.stream(url, ApiProvider.OpenAiCompatible, apiKey, requestBody(messages, streaming = true)) { data ->
                if (data == "[DONE]") return@stream false
                val root = json.parseToJsonElement(data).jsonObject
                require("error" !in root)
                val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@stream true
                val delta = choice["delta"] as? JsonObject
                delta?.get("content")?.jsonPrimitive?.contentOrNull?.let { piece ->
                    text.append(piece)
                    onText(piece)
                }
                delta?.get("tool_calls")?.jsonArray?.forEach { item ->
                    val call = item.jsonObject
                    val index = call["index"]?.jsonPrimitive?.intOrNull
                    require(index != null && index in 0..7)
                    val type = call["type"]?.jsonPrimitive?.contentOrNull
                    require(type == null || type == "function")
                    val partial = tools.getOrPut(index) { PartialTool() }
                    call["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        require(partial.id.isEmpty() || partial.id == it)
                        partial.id = it
                    }
                    val function = call["function"] as? JsonObject
                    function?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        require(partial.name.isEmpty() || partial.name == it)
                        partial.name = it
                    }
                    function?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { partial.arguments.append(it) }
                }
                finishReason = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
                finishReason == null
            }
        } catch (error: ProviderException) {
            if (error.statusCode !in setOf(400, 405, 415, 422, 501)) throw error
            return next(messages).also { streamingSupported = false }
        } catch (_: IllegalArgumentException) {
            throw invalidReply()
        } catch (_: IllegalStateException) {
            throw invalidReply()
        }
        if (regularReply != null) return parseReply(regularReply).also { streamingSupported = false }
        if (finishReason !in setOf("stop", "tool_calls") || (finishReason == "tool_calls" && tools.isEmpty())) {
            throw ProviderException("AI-এর উত্তর অসম্পূর্ণ। আবার নির্দেশ দিন।")
        }
        val calls = tools.values.map { partial ->
            ToolCall(partial.id, function = ToolFunction(partial.name, partial.arguments.toString()))
        }.takeIf { it.isNotEmpty() }
        return validate(ChatMessage("assistant", text.toString().ifBlank { null }, calls))
    }

    private fun parseReply(payload: ProviderPayload): ChatMessage = try {
        val choice = json.parseToJsonElement(payload.bytes.toString(Charsets.UTF_8)).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()?.jsonObject ?: throw invalidReply()
        val finish = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
        if (finish != null && finish !in setOf("stop", "tool_calls")) throw invalidReply()
        val message = choice["message"] ?: throw invalidReply()
        validate(json.decodeFromJsonElement(ChatMessage.serializer(), message))
    } catch (_: IllegalArgumentException) {
        throw invalidReply()
    } catch (_: IllegalStateException) {
        throw invalidReply()
    }

    private fun requestBody(messages: List<ChatMessage>, streaming: Boolean): JsonObject {
        val body = mutableMapOf<String, JsonElement>(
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
        if (streaming) body["stream"] = JsonPrimitive(true)
        return JsonObject(body)
    }

    private fun validate(message: ChatMessage): ChatMessage {
        val calls = message.toolCalls.orEmpty()
        if (message.role != "assistant" || calls.size > 8 ||
            calls.any { it.id.isBlank() || it.function.name.isBlank() || it.type != "function" } ||
            calls.map { it.id }.distinct().size != calls.size) throw invalidReply()
        return message
    }

    private fun invalidReply() = ProviderException("AI-এর উত্তরটি tool calling format-এ নেই। অন্য model বা endpoint বেছে নিন।")

    private class PartialTool {
        var id = ""
        var name = ""
        val arguments = StringBuilder()
    }

    companion object {
        val TOOLS: JsonArray = Json.parseToJsonElement("""
            [{"type":"function","function":{
              "name":"perform_action",
              "description":"Perform one Android action using the latest screen. Wait for the result before the next action.",
              "parameters":{
                "type":"object",
                "properties":{
                  "kind":{"type":"string","enum":["tap","tap_point","long_press","type_text","press_enter","scroll","swipe","back","home","recents","notifications","launch_app","open_url","wait","set_progress","zoom_in","zoom_out","drag"]},
                  "percent":{"type":"number","minimum":0,"maximum":100,"description":"Only for set_progress. Provide slider node_id. zoom_in/out require a content node; drag requires start and end inside that node; use full-display fractions."},
                  "wait_ms":{"type":"integer","minimum":200,"maximum":5000,"description":"Optional duration of wait only, in milliseconds. Waiting can be interrupted."},
                  "description":{"type":"string","description":"Briefly describe this step to the user, preferably in Bengali."},
                  "node_id":{"type":"integer","description":"ID from the latest observation. Required for tap, long_press, type_text and press_enter; optional for scroll. Omit for other actions."},
                  "text":{"type":"string","description":"Replacement text for type_text. No passwords or newline characters."},
                  "direction":{"type":"string","enum":["up","down","left","right"],"description":"For scroll: the direction of content to reveal."},
                  "scroll_amount":{"type":"number","minimum":0.1,"maximum":1,"description":"Only for scroll: fraction of the visible list. Use 0.15 for a little (একটু), 0.1 for a small step, 0.5 for half a page, 1 for a page. Recheck the result."},
                  "package_name":{"type":"string","description":"For launch_app: exact package from the launchable-app list (an exact app label is also accepted)."},
                  "url":{"type":"string","description":"For open_url: a plain http or https page to open directly in the browser."},
                  "start_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "start_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "x":{"type":"number","minimum":0.05,"maximum":0.95,"description":"For tap_point only: normalized full-screen x; requires a fresh inspect_screen result and user confirmation."},
                  "y":{"type":"number","minimum":0.05,"maximum":0.95,"description":"For tap_point only: normalized full-screen y."},
                  "sensitive":{"type":"boolean","description":"True for sending, calling, posting, deleting, non-search form submission or sensitive settings changes. Payment submission is user-only."}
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
