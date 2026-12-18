package com.handfree.app.agent

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class ProviderException(message: String) : IOException(message)

class HttpAgentModel(
    private val endpoint: String,
    private val model: String,
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(70, TimeUnit.SECONDS)
        .callTimeout(75, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) : AgentModel {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    override suspend fun next(messages: List<ChatMessage>): ChatMessage = withContext(Dispatchers.IO) {
        val body = JsonObject(mapOf(
            "model" to JsonPrimitive(model),
            "messages" to json.encodeToJsonElement(messages),
            "tools" to TOOLS,
            "tool_choice" to JsonPrimitive("auto"),
            "parallel_tool_calls" to JsonPrimitive(false),
        ))
        val request = Request.Builder()
            .url(endpoint.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(json.encodeToString(body).toRequestBody("application/json".toMediaType()))
            .build()
        try {
            awaitResponse(client.newCall(request)).use { response ->
                if (!response.isSuccessful) throw ProviderException(when (response.code) {
                    401, 403 -> "AI API key বা অনুমতি সঠিক নয়। সেটিংস দেখুন।"
                    404 -> "API endpoint বা model পাওয়া যায়নি। সেটিংস দেখুন।"
                    429 -> "AI সেবার ব্যবহারসীমা হয়েছে। একটু পরে চেষ্টা করুন বা ব্যালেন্স দেখুন।"
                    in 300..399 -> "API ঠিকানা অন্য ঠিকানায় পাঠাচ্ছে। সরাসরি HTTPS endpoint দিন।"
                    else -> "AI সেবা অনুরোধ গ্রহণ করেনি (HTTP ${response.code})। Tool calling সমর্থিত model ও endpoint দিন।"
                })
                val text = response.body?.string() ?: throw ProviderException("AI থেকে খালি উত্তর এসেছে।")
                try {
                    val message = json.parseToJsonElement(text).jsonObject["choices"]
                        ?.jsonArray?.firstOrNull()?.jsonObject?.get("message")
                        ?: throw IllegalArgumentException("Missing message")
                    json.decodeFromJsonElement(ChatMessage.serializer(), message).also {
                        require(it.role == "assistant")
                        require(it.toolCalls.orEmpty().size <= 8)
                        require(it.toolCalls.orEmpty().all { call -> call.id.isNotBlank() })
                        require(it.toolCalls.orEmpty().map { call -> call.id }.distinct().size == it.toolCalls.orEmpty().size)
                    }
                } catch (_: IllegalArgumentException) {
                    throw ProviderException("AI-এর উত্তরটি tool calling format-এ নেই। অন্য model বা endpoint বেছে নিন।")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (known: ProviderException) {
            throw known
        } catch (_: IOException) {
            throw ProviderException("AI-এর সঙ্গে সংযোগ করা যায়নি। ইন্টারনেট ও API ঠিকানা দেখুন।")
        }
    }

    private suspend fun awaitResponse(call: Call): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    companion object {
        val TOOLS: JsonArray = Json.parseToJsonElement("""
            [{"type":"function","function":{
              "name":"perform_action",
              "description":"Perform one Android action using the latest screen. Wait for the result before the next action.",
              "parameters":{
                "type":"object",
                "properties":{
                  "kind":{"type":"string","enum":["tap","long_press","type_text","scroll","swipe","back","home","recents","notifications","launch_app","wait"]},
                  "description":{"type":"string","description":"Briefly describe this step to the user, preferably in Bengali."},
                  "node_id":{"type":"integer","description":"ID from the latest observation; required for tap, long_press and type_text."},
                  "text":{"type":"string","description":"Replacement text for type_text. No passwords or submit/newline characters."},
                  "direction":{"type":"string","enum":["up","down","left","right"],"description":"For scroll: the direction of content to reveal."},
                  "package_name":{"type":"string","description":"For launch_app: exact package from the launchable-app list."},
                  "start_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "start_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_x":{"type":"number","minimum":0.05,"maximum":0.95},
                  "end_y":{"type":"number","minimum":0.05,"maximum":0.95},
                  "sensitive":{"type":"boolean","description":"True for sending, calling, paying, buying, posting, deleting or changing security settings."}
                },
                "required":["kind","description"],
                "additionalProperties":false
              }
            }}]
        """).jsonArray
    }
}
