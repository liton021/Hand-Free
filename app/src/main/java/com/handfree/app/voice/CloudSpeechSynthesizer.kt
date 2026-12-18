package com.handfree.app.voice

import com.handfree.app.agent.ProviderException
import com.handfree.app.agent.ProviderHttp
import com.handfree.app.data.ApiProvider
import com.handfree.app.data.ModelConnection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlinx.serialization.json.*

data class SpeechAudio(val bytes: ByteArray, val mimeType: String)

class CloudSpeechSynthesizer(
    private val connection: ModelConnection,
    private val voice: String,
    private val http: ProviderHttp = ProviderHttp(),
) {
    suspend fun synthesize(text: String): SpeechAudio {
        require(text.isNotBlank())
        if (connection.provider == ApiProvider.OpenAiCompatible) {
            val body = buildJsonObject {
                put("model", connection.model)
                put("input", text.take(1800))
                put("voice", voice)
                put("response_format", "wav")
            }
            val response = http.post("${connection.endpoint.trimEnd('/')}/audio/speech", connection.provider, connection.apiKey, body)
            if (!response.contentType.startsWith("audio/") && !isWav(response.bytes)) throw ProviderException("TTS সেবা audio ফেরত দেয়নি। Speech API ও model দেখুন।")
            return normalizeAudio(response.bytes, response.contentType)
        }
        val body = buildJsonObject {
            putJsonArray("contents") { add(buildJsonObject {
                put("role", "user")
                putJsonArray("parts") { add(buildJsonObject { put("text", text.take(1800)) }) }
            }) }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) } }
                }
            }
        }
        val response = http.post("${connection.endpoint.trimEnd('/')}/models/${connection.model.removePrefix("models/")}:generateContent",
            connection.provider, connection.apiKey, body)
        try {
            val root = Json.parseToJsonElement(response.bytes.toString(Charsets.UTF_8)).jsonObject
            val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
            val audio = parts?.firstNotNullOfOrNull { it.jsonObject["inlineData"]?.jsonObject ?: it.jsonObject["inline_data"]?.jsonObject }
                ?: throw IllegalArgumentException("No audio")
            val mime = (audio["mimeType"] ?: audio["mime_type"])?.jsonPrimitive?.content ?: "audio/L16;rate=24000"
            val bytes = Base64.getDecoder().decode(audio.getValue("data").jsonPrimitive.content)
            require(bytes.isNotEmpty() && bytes.size <= 16 * 1024 * 1024)
            return normalizeAudio(bytes, mime)
        } catch (_: IllegalArgumentException) {
            throw ProviderException("Google TTS audio পাওয়া যায়নি। Speech generation সমর্থিত model ও voice name দিন।")
        }
    }

    companion object {
        fun isWav(bytes: ByteArray): Boolean = bytes.size >= 12 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" &&
            bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == "WAVE"

        fun normalizeAudio(bytes: ByteArray, mimeType: String): SpeechAudio {
            if (isWav(bytes)) return SpeechAudio(bytes, "audio/wav")
            val mime = mimeType.lowercase()
            if (mime.contains("l16") || mime.contains("pcm")) {
                val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                require(rate in 8000..48000 && bytes.size % 2 == 0)
                // Gemini's audio/L16 output is headerless signed little-endian PCM, 16-bit mono.
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                    .put("RIFF".toByteArray()).putInt(36 + bytes.size).put("WAVEfmt ".toByteArray())
                    .putInt(16).putShort(1.toShort()).putShort(1.toShort()).putInt(rate).putInt(rate * 2)
                    .putShort(2.toShort()).putShort(16.toShort()).put("data".toByteArray()).putInt(bytes.size).array()
                return SpeechAudio(header + bytes, "audio/wav")
            }
            require(mime.startsWith("audio/"))
            return SpeechAudio(bytes, mimeType)
        }
    }
}
