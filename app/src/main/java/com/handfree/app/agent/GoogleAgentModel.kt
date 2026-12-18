package com.handfree.app.agent

import com.handfree.app.data.ApiProvider
import com.handfree.app.data.ModelConnection
import java.util.UUID
import kotlinx.serialization.json.*

/** Native Gemini protocol: preserves the model's opaque thought signatures across tool turns. */
class GoogleAgentModel(
    private val connection: ModelConnection,
    private val http: ProviderHttp = ProviderHttp(),
    private val toolsEnabled: Boolean = true,
) : AgentModel {
    override suspend fun next(messages: List<ChatMessage>): ChatMessage {
        val contents = mutableListOf<JsonObject>()
        val calls = messages.flatMap { it.toolCalls.orEmpty() }.associateBy { it.id }
        messages.filter { it.role != "system" }.forEach { message ->
            val role = if (message.role == "assistant") "model" else "user"
            val parts = message.providerParts ?: buildJsonArray {
                if (message.role == "tool") {
                    val call = calls[message.toolCallId] ?: error("Tool result has no matching call.")
                    add(buildJsonObject {
                        putJsonObject("functionResponse") {
                            put("name", call.function.name)
                            call.providerId?.let { put("id", it) }
                            putJsonObject("response") { put("result", message.content.orEmpty()) }
                        }
                    })
                } else {
                    message.content?.takeIf { it.isNotBlank() }?.let { text -> add(buildJsonObject { put("text", text) }) }
                    message.toolCalls.orEmpty().forEach { call -> add(buildJsonObject {
                        putJsonObject("functionCall") {
                            put("name", call.function.name)
                            put("args", Json.parseToJsonElement(call.function.arguments))
                            call.providerId?.let { put("id", it) }
                        }
                    }) }
                }
                message.image?.let { image -> add(buildJsonObject {
                    putJsonObject("inlineData") { put("mimeType", image.mimeType); put("data", image.base64) }
                }) }
            }
            if (contents.lastOrNull()?.get("role")?.jsonPrimitive?.content == role) {
                val previous = contents.removeAt(contents.lastIndex)
                contents += buildJsonObject { put("role", role); put("parts", JsonArray(previous.getValue("parts").jsonArray + parts)) }
            } else contents += buildJsonObject { put("role", role); put("parts", parts) }
        }
        val body = buildJsonObject {
            put("contents", JsonArray(contents))
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { add(buildJsonObject { put("text", messages.filter { it.role == "system" }.joinToString("\n") { it.content.orEmpty() }) }) }
            }
            if (toolsEnabled) {
                putJsonArray("tools") { add(buildJsonObject {
                    put("functionDeclarations", JsonArray(HttpAgentModel.TOOLS.map { tool ->
                        val function = tool.jsonObject.getValue("function").jsonObject
                        buildJsonObject {
                            put("name", function.getValue("name"))
                            put("description", function.getValue("description"))
                            put("parametersJsonSchema", function.getValue("parameters"))
                        }
                    }))
                }) }
                putJsonObject("toolConfig") { putJsonObject("functionCallingConfig") { put("mode", "AUTO") } }
            }
        }
        val response = http.post("${connection.endpoint.trimEnd('/')}/models/${connection.model.removePrefix("models/")}:generateContent",
            ApiProvider.Google, connection.apiKey, body)
        try {
            val root = Json.parseToJsonElement(response.bytes.toString(Charsets.UTF_8)).jsonObject
            val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?: throw IllegalArgumentException("Missing model content")
            val toolCalls = parts.mapNotNull { part ->
                val call = part.jsonObject["functionCall"]?.jsonObject ?: return@mapNotNull null
                val providerId = call["id"]?.jsonPrimitive?.contentOrNull
                ToolCall(providerId ?: "google_${UUID.randomUUID()}", function = ToolFunction(
                    call.getValue("name").jsonPrimitive.content, call["args"]?.toString() ?: "{}"), providerId = providerId)
            }
            require(toolCalls.size <= 8 && toolCalls.map { it.id }.distinct().size == toolCalls.size)
            val text = parts.filter { it.jsonObject["thought"]?.jsonPrimitive?.booleanOrNull != true }
                .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("\n").ifBlank { null }
            require(text != null || toolCalls.isNotEmpty())
            return ChatMessage("assistant", text, toolCalls.takeIf { it.isNotEmpty() }, providerParts = parts)
        } catch (_: IllegalArgumentException) {
            throw ProviderException("Google মডেল ব্যবহারযোগ্য উত্তর দেয়নি। Model ID, function calling ও vision সমর্থন দেখুন।")
        }
    }
}
