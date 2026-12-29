package com.handfree.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.handfree.app.agent.LiveRoute
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class ApiProvider(val label: String) { Google("Google Gemini"), OpenAiCompatible("OpenAI-compatible") }

enum class ModelRole(val label: String) { Agent("কাজ ও উত্তর"), Vision("ভিশন"), Speech("কণ্ঠ") }

@Serializable
enum class VisionMode { Automatic, Separate, Off }

@Serializable
enum class SpeechMode { Cloud, Device }

@Serializable
enum class VoiceEngine { Classic, GeminiLive }

@Serializable
data class ModelConnection(
    val provider: ApiProvider = ApiProvider.Google,
    val endpoint: String = GOOGLE_ENDPOINT,
    val model: String = "gemini-3.8-flash",
    val apiKey: String = "",
    val useAgentKey: Boolean = false,
    val supportsVision: Boolean = true,
) {
    fun formatError(): String? = endpointError(endpoint) ?: when {
        model.isBlank() -> "Model ID দিন।"
        model.any { it.isISOControl() } -> "Model ID-তে control character দেওয়া যাবে না।"
        provider == ApiProvider.Google && !Regex("[a-zA-Z0-9_.-]+").matches(model.trim().removePrefix("models/")) -> "Google-এর সঠিক model ID দিন।"
        apiKey.any { it == '\n' || it == '\r' } -> "সঠিক API key দিন।"
        else -> null
    }

    companion object {
        const val GOOGLE_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta"
        const val OPENAI_ENDPOINT = "https://api.openai.com/v1"

        fun defaults(role: ModelRole, provider: ApiProvider = ApiProvider.Google) = ModelConnection(
            provider = provider,
            endpoint = if (provider == ApiProvider.Google) GOOGLE_ENDPOINT else OPENAI_ENDPOINT,
            model = when {
                provider == ApiProvider.Google && role == ModelRole.Speech -> "gemini-3.8-flash-tts"
                provider == ApiProvider.Google -> "gemini-3.8-flash"
                role == ModelRole.Speech -> "gpt-4o-mini-tts"
                else -> "gpt-4.1-mini"
            },
            useAgentKey = role != ModelRole.Agent,
        )

        fun endpointError(value: String): String? = runCatching {
            val uri = URI(value.trim())
            if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null || uri.fragment != null || uri.query != null) {
                "https:// দিয়ে শুরু হওয়া API base URL দিন; query বা password যুক্ত করবেন না।"
            } else null
        }.getOrElse { "সঠিক API base URL দিন।" }
    }
}

@Serializable
data class AppSettings(
    val agent: ModelConnection = ModelConnection.defaults(ModelRole.Agent),
    val vision: ModelConnection = ModelConnection.defaults(ModelRole.Vision),
    val speech: ModelConnection = ModelConnection.defaults(ModelRole.Speech),
    val visionMode: VisionMode = VisionMode.Automatic,
    val speechMode: SpeechMode = SpeechMode.Cloud,
    val voice: String = "Kore",
    val deviceVoiceFallback: Boolean = true,
    val language: String = "bn-BD",
    val preferOnDevice: Boolean = true,
    val disclosureAccepted: Boolean = false,
    val speakReplies: Boolean = false,
    val voiceEngine: VoiceEngine = VoiceEngine.Classic,
    val liveModel: String = "gemini-4-live",
    // Null keeps existing Google Live profiles usable. An explicitly cleared key stays empty.
    val liveKey: String? = null,
    val liveVoice: String? = null,
    val liveSpeakReplies: Boolean = false,
    val liveWakeWord: Boolean = false,
    val liveContextTokens: Int = 65_000,
    val liveSummaryTokens: Int = 8_000,
    val liveScreenFrames: Boolean = true,
    val liveRoutes: List<LiveRoute> = emptyList(),
    val customFirst: Boolean = false,
    val voiceOnly: Boolean = false,
    val allowLibrary: Boolean = false,
    val allowMedia: Boolean = false,
    val browserDirectOpen: Boolean = true,
) {
    val configured: Boolean get() = configurationError() == null
    val live: Boolean get() = voiceEngine == VoiceEngine.GeminiLive
    val googleLiveKey: String get() = liveKey ?: agent.apiKey.takeIf {
        agent.provider == ApiProvider.Google && agent.endpoint.trim().trimEnd('/') == ModelConnection.GOOGLE_ENDPOINT
    }.orEmpty()
    val googleLiveVoice: String get() = liveVoice ?: if (speech.provider == ApiProvider.Google) voice else "Kore"
    val usesVisionHelper: Boolean get() = visionMode == VisionMode.Separate || (visionMode == VisionMode.Automatic && !agent.supportsVision)

    fun connection(role: ModelRole) = when (role) {
        ModelRole.Agent -> agent
        ModelRole.Vision -> vision
        ModelRole.Speech -> speech
    }

    fun withConnection(role: ModelRole, connection: ModelConnection) = when (role) {
        ModelRole.Agent -> copy(agent = connection.copy(useAgentKey = false))
        ModelRole.Vision -> copy(vision = connection)
        ModelRole.Speech -> copy(speech = connection)
    }

    fun canShareAgentKey(connection: ModelConnection): Boolean = connection.provider == agent.provider &&
        connection.endpoint.trim().trimEnd('/') == agent.endpoint.trim().trimEnd('/')

    fun resolved(role: ModelRole): ModelConnection {
        val profile = connection(role)
        if (!profile.useAgentKey || role == ModelRole.Agent) return profile
        require(canShareAgentKey(profile)) { "ভিন্ন সেবা বা URL-এর জন্য আলাদা API key দিন।" }
        return profile.copy(apiKey = agent.apiKey)
    }

    fun liveConfigurationError(): String? {
        if (voiceEngine != VoiceEngine.GeminiLive) return null
        if (liveRoutes.size > 6) return "সর্বোচ্চ ছয়টি বিকল্প সংযোগ রাখা যায়।"
        liveRoutes.forEachIndexed { index, route -> route.error()?.let { return "সংযোগ ${index + 1}: $it" } }
        if (liveRoutes.any { !it.tested }) return "প্রতিটি নিজস্ব Live সংযোগ পরীক্ষা করুন।"
        if (liveRoutes.distinctBy { it.url to it.model }.size != liveRoutes.size) return "একই URL ও মডেল দুবার দেওয়া হয়েছে।"
        if (googleLiveKey.trim().any { it.code !in 33..126 }) return "Google API key পরীক্ষা করুন।"
        val model = liveModel.trim().removePrefix("models/")
        if (model.isBlank()) return "Live model ID দিন।"
        if (!Regex("[a-zA-Z0-9_.-]+").matches(model)) return "Live model ID-তে শুধু অক্ষর, সংখ্যা, _, ., - দিন।"
        if (liveContextTokens !in 5_000..128_000) return "Live context সীমা 5000 থেকে 128000-এর মধ্যে দিন।"
        if (liveSummaryTokens !in 1_000..16_000) return "Live summary সীমা 1000 থেকে 16000-এর মধ্যে দিন।"
        if (googleLiveVoice.isBlank() || googleLiveVoice.any { it.isISOControl() }) return "কণ্ঠ: Live voice name দিন।"
        return null
    }

    fun configurationError(): String? {
        if (live) return liveConfigurationError() ?: if (googleLiveKey.isBlank() && !(customFirst && liveRoutes.isNotEmpty())) "Gemini Live-এর জন্য Google API key দিন।" else null
        for (role in ModelRole.entries) {
            val connection = connection(role)
            if (role != ModelRole.Agent && connection.useAgentKey && !canShareAgentKey(connection)) {
                return "${role.label}: ভিন্ন সেবা বা URL-এর জন্য আলাদা API key দিন।"
            }
            if (role == ModelRole.Vision && !usesVisionHelper) continue
            if (role == ModelRole.Speech && (!speakReplies || speechMode == SpeechMode.Device)) continue
            connection.formatError()?.let { return "${role.label}: $it" }
            if (resolved(role).apiKey.isBlank()) return "${role.label}: API key দিন।"
        }
        if (speakReplies && speechMode == SpeechMode.Cloud && voice.isBlank()) return "কণ্ঠ: voice name দিন।"
        return null
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("hand_free_settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun library(): PersonalLibrary = prefs.getString("personal_v1", null)?.let {
        json.decodeFromString<PersonalLibrary>(decrypt(it))
    } ?: PersonalLibrary()

    fun updateLibrary(update: (PersonalLibrary) -> PersonalLibrary): PersonalLibrary = synchronized(libraryLock) {
        val next = update(library())
        check(prefs.edit().putString("personal_v1", encrypt(json.encodeToString(next))).commit())
        next
    }

    fun load(): AppSettings {
        val saved = prefs.getString("configuration_v2", null)
        if (saved != null) return runCatching { json.decodeFromString<AppSettings>(decrypt(saved)) }.getOrDefault(AppSettings())
        if (prefs.contains("endpoint")) {
            // Preserve the first preview's provider configuration. New screenshot disclosure is required.
            return AppSettings(
                agent = ModelConnection.defaults(ModelRole.Agent, ApiProvider.OpenAiCompatible).copy(
                    endpoint = prefs.getString("endpoint", ModelConnection.OPENAI_ENDPOINT).orEmpty(),
                    model = prefs.getString("model", "gpt-4.1-mini").orEmpty(),
                    apiKey = runCatching { decrypt(prefs.getString("api_key", "").orEmpty()) }.getOrDefault(""),
                ),
                speechMode = SpeechMode.Device,
                language = prefs.getString("language", "bn-BD").orEmpty(),
                preferOnDevice = prefs.getBoolean("on_device", true),
            )
        }
        // The serialized default remains Classic for installations that predate the engine selector.
        return AppSettings(voiceEngine = VoiceEngine.GeminiLive)
    }

    fun save(settings: AppSettings) {
        if (!settings.live) ModelRole.entries.forEach { require(settings.connection(it).formatError() == null) }
        settings.liveConfigurationError()?.let { require(false) { it } }
        val cleaned = ModelRole.entries.fold(settings) { current, role ->
            val connection = current.connection(role)
            val model = if (connection.provider == ApiProvider.Google) connection.model.trim().removePrefix("models/") else connection.model.trim()
            current.withConnection(role, connection.copy(endpoint = connection.endpoint.trim().trimEnd('/'), model = model, apiKey = connection.apiKey.trim()))
        }.copy(
            liveModel = settings.liveModel.trim().removePrefix("models/"),
            liveKey = settings.liveKey?.trim(),
            liveVoice = settings.liveVoice?.trim(),
            voice = settings.voice.trim(),
        )
        val encrypted = encrypt(json.encodeToString(cleaned))
        check(prefs.edit().putString("configuration_v2", encrypted)
            .remove("endpoint").remove("model").remove("api_key").remove("disclosure").commit()) { "সেটিংস সেভ করা যায়নি।" }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        if (value.isBlank()) return ""
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    companion object {
        private const val KEY_ALIAS = "hand_free_api_key_v1"
        private val libraryLock = Any()
    }
}
