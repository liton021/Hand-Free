package com.handfree.app.agent

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class LiveFunctionCall(val id: String, val name: String, val arguments: JsonObject)

data class LiveAudioChunk(val bytes: ByteArray, val mimeType: String)

data class LiveUsage(
    val promptTokens: Int = 0,
    val responseTokens: Int = 0,
    val totalTokens: Int = 0,
)

data class LiveToolResult(val id: String, val name: String, val result: String)

data class LiveServerMessage(
    val setupComplete: Boolean = false,
    val audio: List<LiveAudioChunk> = emptyList(),
    val invalidAudio: Boolean = false,
    val inputTranscription: String? = null,
    val interimInputTranscription: String? = null,
    val outputTranscription: String? = null,
    val interrupted: Boolean = false,
    val generationComplete: Boolean = false,
    val turnComplete: Boolean = false,
    val waitingForInput: Boolean = false,
    val interactionStatus: String? = null,
    val toolCalls: List<LiveFunctionCall> = emptyList(),
    val cancelledToolIds: List<String> = emptyList(),
    val goAwayTimeLeft: String? = null,
    val resumptionHandle: String? = null,
    val resumable: Boolean? = null,
    val usage: LiveUsage? = null,
    val voiceActivity: String? = null,
    val error: String? = null,
    val errorCode: Int? = null,
)

/** Pure protocol adapter for Gemini Live BidiGenerateContent over WebSocket. */
object LiveProtocol {
    const val AUDIO_INPUT_MIME = "audio/pcm;rate=16000"
    const val AUDIO_OUTPUT_MIME = "audio/pcm;rate=24000"
    const val VIDEO_MIME = "image/jpeg"

    private val getScreen = buildJsonObject {
        put("name", "get_screen")
        put("description", "Read the current Android Accessibility tree and its node IDs. Call this before each screen action in a browser, and before using node IDs when no recent tool observation is available.")
        put("behavior", "BLOCKING")
        putJsonObject("parametersJsonSchema") {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("reason") {
                    put("type", "string")
                    put("description", "Briefly state what screen information is needed.")
                }
            }
            put("additionalProperties", false)
        }
    }

    private val readBrowser = buildJsonObject {
        put("name", "read_browser")
        put("description", "Read the current browser page as structured text: address bar text, page title and the visible page text in reading order. Call this in a browser when the frames are unclear or before summarizing a page.")
        put("behavior", "BLOCKING")
        putJsonObject("parametersJsonSchema") {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("max_chars") {
                    put("type", "integer")
                    put("description", "Maximum page characters to return (500-12000).")
                }
            }
            put("additionalProperties", false)
        }
    }

    private val performActionParameters = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            fun field(name: String, type: String, description: String) = putJsonObject(name) {
                put("type", type); put("description", description)
            }
            putJsonObject("kind") {
                put("type", "string"); putJsonArray("enum") { DeviceAction.kinds.forEach { add(JsonPrimitive(it)) } }
            }
            field("description", "string", "Describe this single action to the user, briefly in Bengali.")
            field("node_id", "integer", "Latest visible target ID. For insert_text use the focused document editor. Omit only for the explicitly reported Google Docs cursor, navigation or untargeted actions.")
            field("text", "string", "type_text replaces a single-line field, no newlines. insert_text adds original text including newlines at the focused document cursor with local confirmation. No secrets, no Enter or submission.")
            field("direction", "string", "For scroll: up, down, left, right (direction of content to reveal).")
            field("scroll_amount", "number", "Scroll fraction 0.1 to 1; use 0.15 for একটু, 1 for a page.")
            field("percent", "number", "Slider target 0 to 100. Requires node_id.")
            field("wait_ms", "integer", "Interruptible wait of 200 to 5000 milliseconds.")
            field("package_name", "string", "For launch_app: exact launchable package or app label.")
            field("url", "string", "For open_url: a plain HTTP(S) address.")
            for (name in listOf("x", "y", "start_x", "start_y", "end_x", "end_y")) {
                putJsonObject(name) {
                    put("type", "number"); put("minimum", 0.05); put("maximum", 0.95)
                    put("description", if (name.length == 1) "tap_point only: full-display fraction, requires a fresh matching frame and approval." else "Full-display fraction for swipe or drag.")
                }
            }
            field("sensitive", "boolean", "True for sending, calling, posting, deleting, submitting and sensitive settings. Payment submission is user-only.")
        }
        putJsonArray("required") { add(JsonPrimitive("kind")); add(JsonPrimitive("description")) }
        put("additionalProperties", false)
    }

    private val defaultTools: JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("name", "perform_action")
            put("description", "Perform exactly one Android action using the latest observation. Wait for its fresh observation result before the next action.")
            put("behavior", "BLOCKING")
            put("parametersJsonSchema", performActionParameters)
        })
        add(getScreen)
        add(readBrowser)
        add(buildJsonObject {
            put("name", "numbered_controls")
            put("description", "show labels clickable buttons. grid shows a 3x3 grid for visual targets. refine subdivides a grid number. tap selects a displayed button or grid cell. Use tap/refine only on a subsequent explicit user request. hide clears either mode.")
            put("behavior", "BLOCKING")
            putJsonObject("parametersJsonSchema") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("operation") {
                        put("type", "string")
                        putJsonArray("enum") { listOf("show", "hide", "tap", "grid", "refine").forEach { add(JsonPrimitive(it)) } }
                    }
                    putJsonObject("number") { put("type", "integer"); put("minimum", 1); put("maximum", 40) }
                    putJsonObject("sensitive") {
                        put("type", "boolean")
                        put("description", "Mark any sensitive tap for confirmation just like perform_action.")
                    }
                }
                putJsonArray("required") { add(JsonPrimitive("operation")) }
                put("additionalProperties", false)
            }
        })
    }

    fun setup(
        model: String,
        systemPrompt: String,
        voice: String,
        contextTokens: Int,
        summaryTokens: Int = 8_000,
        resumptionHandle: String? = null,
        extraTools: List<JsonObject> = emptyList(),
        screenTools: Boolean = true,
    ): JsonObject {
        val budget = contextTokens.coerceIn(5_000, 128_000)
        val trigger = (budget * 80 / 100).coerceIn(5_000, 128_000)
        val target = summaryTokens.coerceIn(1_000, 16_000)
            .coerceAtMost((trigger - 1_000).coerceAtLeast(1_000))
        return buildJsonObject {
            putJsonObject("setup") {
                put("model", "models/${model.trim().removePrefix("models/")}")
                putJsonObject("generationConfig") {
                    putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                    putJsonObject("speechConfig") {
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                        }
                    }
                }
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { add(buildJsonObject { put("text", systemPrompt) }) }
                }
                val declarations = (if (screenTools) defaultTools.toList() else emptyList()) + extraTools
                if (declarations.isNotEmpty()) putJsonArray("tools") {
                    add(buildJsonObject { put("functionDeclarations", JsonArray(declarations)) })
                }
                putJsonObject("realtimeInputConfig") {
                    putJsonObject("automaticActivityDetection") {
                        put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                        put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                        put("prefixPaddingMs", 120)
                        put("silenceDurationMs", 450)
                    }
                    put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                }
                putJsonObject("inputAudioTranscription") { }
                putJsonObject("outputAudioTranscription") { }
                putJsonObject("contextWindowCompression") {
                    put("triggerTokens", trigger.toString())
                    putJsonObject("slidingWindow") { put("targetTokens", target.toString()) }
                }
                putJsonObject("sessionResumption") {
                    resumptionHandle?.takeIf { it.isNotBlank() }?.let { put("handle", it) }
                }
            }
        }
    }

    fun realtimeAudio(bytes: ByteArray): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("data", Base64.getEncoder().encodeToString(bytes))
                put("mimeType", AUDIO_INPUT_MIME)
            }
        }
    }

    fun realtimeAudioEnd(): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") { put("audioStreamEnd", true) }
    }

    fun realtimeVideo(jpeg: ByteArray): JsonObject = realtimeVideo(Base64.getEncoder().encodeToString(jpeg))

    fun realtimeVideo(encodedJpeg: String): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("video") {
                put("data", encodedJpeg)
                put("mimeType", VIDEO_MIME)
            }
        }
    }

    fun toolResponse(responses: List<LiveToolResult>): JsonObject = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                responses.forEach { response ->
                    add(buildJsonObject {
                        if (response.id.isNotBlank()) put("id", response.id)
                        put("name", response.name)
                        putJsonObject("response") { put("result", response.result) }
                    })
                }
            }
        }
    }

    fun parse(raw: String): LiveServerMessage {
        val root = Json.parseToJsonElement(raw).jsonObject
        val server = (root["serverContent"] ?: root["server_content"]) as? JsonObject
        val audio = mutableListOf<LiveAudioChunk>()
        var invalidAudio = false
        val parts = ((server?.get("modelTurn") ?: server?.get("model_turn")) as? JsonObject)?.get("parts") as? JsonArray
        parts.orEmpty().forEach { element ->
            val part = element as? JsonObject ?: return@forEach
            val inline = (part["inlineData"] ?: part["inline_data"]) as? JsonObject ?: return@forEach
            val data = inline["data"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val mime = (inline["mimeType"] ?: inline["mime_type"])?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: AUDIO_OUTPUT_MIME
            val format = mime.lowercase().split(';').map { it.trim().replace(" ", "") }
            if (!format.first().startsWith("audio/")) return@forEach
            val pcm = format.first() == "audio/pcm" && format.drop(1).all {
                it in setOf("", "rate=24000", "channels=1", "encoding=s16le")
            }
            val bytes = if (pcm && data.length <= 2_000_000) runCatching {
                Base64.getDecoder().decode(data.replace("\n", "").replace("\r", "").replace('-', '+').replace('_', '/'))
            }.getOrNull() else null
            if (bytes == null || bytes.isEmpty() || bytes.size % 2 != 0) invalidAudio = true
            else audio += LiveAudioChunk(bytes, mime)
        }
        val toolCalls = (root["toolCall"] as? JsonObject)?.get("functionCalls")?.jsonArray?.toList().orEmpty().mapNotNull { element ->
            val call = element as? JsonObject ?: return@mapNotNull null
            val name = call["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = call["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val args = call["args"] as? JsonObject ?: JsonObject(emptyMap())
            LiveFunctionCall(id, name, args)
        }
        val cancelled = (root["toolCallCancellation"] as? JsonObject)?.get("ids")?.jsonArray?.mapNotNull {
            it.jsonPrimitive.contentOrNull?.takeIf { value -> value.isNotBlank() }
        }.orEmpty()
        val update = root["sessionResumptionUpdate"] as? JsonObject
        val usage = (root["usageMetadata"] as? JsonObject)?.let { meta ->
            val prompt = meta.intValue("promptTokenCount")
            val response = meta.intValue("responseTokenCount")
            val total = meta.intValue("totalTokenCount").takeIf { it > 0 } ?: (prompt + response)
            LiveUsage(
                promptTokens = prompt,
                responseTokens = response,
                totalTokens = total,
            )
        }
        val failure = root["error"] as? JsonObject
        val errorCode = failure?.intValue("code")?.takeIf { it in 400..599 } ?: when (failure?.get("status")?.jsonPrimitive?.contentOrNull) {
            "RESOURCE_EXHAUSTED" -> 429
            "UNAUTHENTICATED" -> 401
            "INVALID_ARGUMENT" -> 400
            "PERMISSION_DENIED" -> 403
            "NOT_FOUND" -> 404
            "UNAVAILABLE" -> 503
            "INTERNAL" -> 500
            else -> null
        }
        val error = when (val value = root["error"]) {
            null -> null
            is JsonObject -> {
                val status = value["status"]?.jsonPrimitive?.contentOrNull?.takeIf { it in setOf(
                    "RESOURCE_EXHAUSTED", "UNAUTHENTICATED", "INVALID_ARGUMENT", "PERMISSION_DENIED", "UNAVAILABLE", "NOT_FOUND", "INTERNAL") }
                if (status.isNullOrBlank()) "Live সেবা একটি ত্রুটি পাঠিয়েছে।" else "Live সেবা ত্রুটি পাঠিয়েছে ($status)।"
            }
            else -> "Live সেবা একটি ত্রুটি পাঠিয়েছে।"
        }
        return LiveServerMessage(
            setupComplete = root["setupComplete"] != null || root["setup_complete"] != null,
            audio = audio,
            invalidAudio = invalidAudio,
            inputTranscription = (server?.get("inputTranscription") ?: server?.get("input_transcription"))?.textValue(),
            interimInputTranscription = server?.get("interimInputTranscription")?.textValue(),
            outputTranscription = (server?.get("outputTranscription") ?: server?.get("output_transcription"))?.textValue(),
            interrupted = server?.get("interrupted")?.jsonPrimitive?.booleanOrNull == true,
            generationComplete = server?.get("generationComplete")?.jsonPrimitive?.booleanOrNull == true,
            turnComplete = (server?.get("turnComplete") ?: server?.get("turn_complete"))?.jsonPrimitive?.booleanOrNull == true,
            waitingForInput = server?.get("waitingForInput")?.jsonPrimitive?.booleanOrNull == true,
            interactionStatus = server?.get("interactionStatus")?.jsonPrimitive?.contentOrNull,
            toolCalls = toolCalls,
            cancelledToolIds = cancelled,
            goAwayTimeLeft = (root["goAway"] as? JsonObject)?.get("timeLeft")?.jsonPrimitive?.contentOrNull,
            resumptionHandle = update?.get("newHandle")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            resumable = update?.get("resumable")?.jsonPrimitive?.booleanOrNull,
            usage = usage,
            voiceActivity = (root["voiceActivity"] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull,
            error = error,
            errorCode = errorCode,
        )
    }

    private fun JsonObject.intValue(name: String): Int {
        val value = get(name) ?: return 0
        return value.jsonPrimitive.intOrNull ?: value.jsonPrimitive.contentOrNull?.toIntOrNull() ?: 0
    }

    private fun JsonElement.textValue(): String? =
        (this as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}
