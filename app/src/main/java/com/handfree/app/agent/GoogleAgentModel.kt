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
) : StreamingAgentModel {
    private val url = "${connection.endpoint.trimEnd('/')}/models/${connection.model.removePrefix("models/")}"
    private var streamingSupported = true

    override suspend fun next(messages: List<ChatMessage>): ChatMessage = parseReply(
        http.post("$url:generateContent", ApiProvider.Google, connection.apiKey, requestBody(messages)),
    )

    override suspend fun streamNext(messages: List<ChatMessage>, onText: (String) -> Unit): ChatMessage {
        if (!streamingSupported) return next(messages)
        val parts = mutableListOf<JsonElement>()
        var finishReason: String? = null
        val regularReply = try {
            http.stream("$url:streamGenerateContent?alt=sse", ApiProvider.Google, connection.apiKey, requestBody(messages)) { data ->
                if (data == "[DONE]") return@stream false
                val root = Json.parseToJsonElement(data).jsonObject
                val promptFeedback = root["promptFeedback"] as? JsonObject
                require("error" !in root && promptFeedback?.containsKey("blockReason") != true)
                val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@stream true
                val newParts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray
                newParts.orEmpty().forEach { part ->
                    parts += part
                    replyText(part.jsonObject)?.let(onText)
                }
                finishReason = candidate["finishReason"]?.jsonPrimitive?.contentOrNull
                finishReason == null
            }
        } catch (error: ProviderException) {
            if (error.statusCode !in setOf(404, 405, 501)) throw error
            return next(messages).also { streamingSupported = false }
        } catch (_: IllegalArgumentException) {
            throw invalidReply()
        } catch (_: IllegalStateException) {
            throw invalidReply()
        }
        if (regularReply != null) return parseReply(regularReply).also { streamingSupported = false }
        if (finishReason != "STOP") throw invalidReply()
        return parseParts(JsonArray(parts), separator = "")
    }

    private fun parseReply(payload: ProviderPayload): ChatMessage = try {
        val candidate = Json.parseToJsonElement(payload.bytes.toString(Charsets.UTF_8)).jsonObject["candidates"]
            ?.jsonArray?.firstOrNull()?.jsonObject ?: throw invalidReply()
        val finish = candidate["finishReason"]?.jsonPrimitive?.contentOrNull
        if (finish != null && finish != "STOP") throw invalidReply()
        val parts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray ?: throw invalidReply()
        parseParts(parts, separator = "\n")
    } catch (_: IllegalArgumentException) {
        throw invalidReply()
    } catch (_: IllegalStateException) {
        throw invalidReply()
    }

    private fun parseParts(parts: JsonArray, separator: String): ChatMessage = try {
        val objects = parts.map { it.jsonObject }
        val calls = objects.mapNotNull { part ->
            val call = part["functionCall"]?.jsonObject ?: return@mapNotNull null
            val name = call["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: throw invalidReply()
            val arguments = call["args"]?.jsonObject?.toString() ?: "{}"
            val providerId = call["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ToolCall(providerId ?: "google_${UUID.randomUUID()}", function = ToolFunction(name, arguments), providerId = providerId)
        }
        val text = objects.mapNotNull { replyText(it) }.joinToString(separator).ifBlank { null }
        if (calls.size > 8 || calls.map { it.id }.distinct().size != calls.size ||
            (calls.isEmpty() && text == null)) throw invalidReply()
        ChatMessage("assistant", text, calls.takeIf { it.isNotEmpty() }, providerParts = parts)
    } catch (_: IllegalArgumentException) {
        throw invalidReply()
    } catch (_: IllegalStateException) {
        throw invalidReply()
    }

    private fun replyText(part: JsonObject): String? = if (part["thought"]?.jsonPrimitive?.booleanOrNull == true) null
        else part["text"]?.jsonPrimitive?.contentOrNull

    private fun invalidReply() = ProviderException("Google মডেল ব্যবহারযোগ্য উত্তর দেয়নি। Model ID, function calling ও vision সমর্থন দেখুন।")

    private fun requestBody(messages: List<ChatMessage>): JsonObject {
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
                    message.content?.takeIf { it.isNotBlank() }?.let { add(buildJsonObject { put("text", it) }) }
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
        return buildJsonObject {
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
    }
}
