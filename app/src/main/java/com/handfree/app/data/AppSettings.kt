package com.handfree.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.handfree.app.agent.LiveRoute
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable
data class AppSettings(
    val language: String = "bn-BD",
    val disclosureAccepted: Boolean = false,
    val liveModel: String = "gemini-4-live",
    val liveKey: String = "",
    val liveVoice: String = "Kore",
    val liveSpeakReplies: Boolean = true,
    val liveWakeWord: Boolean = false,
    val keepLiveAfterWake: Boolean = false,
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
    override fun toString() = "AppSettings(Gemini Live)"

    fun liveConfigurationError(): String? {
        if (liveRoutes.size > 6) return "সর্বোচ্চ ছয়টি বিকল্প সংযোগ রাখা যায়।"
        liveRoutes.forEachIndexed { index, route -> route.error()?.let { return "সংযোগ ${index + 1}: $it" } }
        if (liveRoutes.any { !it.tested }) return "প্রতিটি নিজস্ব Live সংযোগ পরীক্ষা করুন।"
        if (liveRoutes.distinctBy { it.url to it.model }.size != liveRoutes.size) return "একই URL ও মডেল দুবার দেওয়া হয়েছে।"
        if (liveKey.trim().any { it.code !in 33..126 }) return "Google API key পরীক্ষা করুন।"
        val model = liveModel.trim().removePrefix("models/")
        if (model.isBlank()) return "Live model ID দিন।"
        if (!Regex("[a-zA-Z0-9_.-]{1,128}").matches(model)) return "Live model ID-তে শুধু অক্ষর, সংখ্যা, _, ., - দিন।"
        if (liveContextTokens !in 5_000..128_000 || liveSummaryTokens !in 1_000..16_000) return "Live context সীমা পরীক্ষা করুন।"
        if (liveVoice.isBlank() || liveVoice.any { it.isISOControl() }) return "Gemini Live-এর কণ্ঠের নাম দিন।"
        return null
    }

    fun configurationError(): String? = liveConfigurationError() ?: if (liveKey.isBlank() && !(customFirst && liveRoutes.isNotEmpty()))
        "Gemini Live-এর জন্য Google API key দিন।" else null

    fun normalized() = copy(liveModel = liveModel.trim().removePrefix("models/"), liveKey = liveKey.trim(), liveVoice = liveVoice.trim())

    fun sameSharingAs(old: AppSettings) = liveScreenFrames == old.liveScreenFrames && liveWakeWord == old.liveWakeWord &&
        keepLiveAfterWake == old.keepLiveAfterWake &&
        voiceOnly == old.voiceOnly && liveRoutes == old.liveRoutes && customFirst == old.customFirst &&
        allowLibrary == old.allowLibrary && allowMedia == old.allowMedia && liveKey == old.liveKey && liveModel == old.liveModel
}

private val settingsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Only migrate the old Live profile. An explicit empty key must never resurrect a deleted key. */
internal fun migrateLiveSettings(source: String): AppSettings {
    val raw = settingsJson.parseToJsonElement(source).jsonObject
    fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val agent = raw["agent"] as? JsonObject
    val previousGoogle = agent?.takeIf {
        it.string("provider") == "Google" && it.string("endpoint")?.trim()?.trimEnd('/') == "https://generativelanguage.googleapis.com/v1beta"
    }
    val key = raw.string("liveKey") ?: previousGoogle?.string("apiKey").orEmpty()
    val voice = raw.string("liveVoice") ?: raw.string("voice")?.takeIf {
        (raw["speech"] as? JsonObject)?.string("provider") == "Google" && it.isNotBlank()
    } ?: "Kore"
    // v2 wrote false even when the user never touched the quiet switch. Start audibly once,
    // disclose it before connecting, then preserve any explicit choice in v3.
    val migrated = JsonObject(raw + mapOf("liveKey" to JsonPrimitive(key), "liveVoice" to JsonPrimitive(voice),
        "liveSpeakReplies" to JsonPrimitive(true), "disclosureAccepted" to JsonPrimitive(false)))
    return settingsJson.decodeFromJsonElement<AppSettings>(migrated).normalized()
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("hand_free_settings", Context.MODE_PRIVATE)
    private val json = settingsJson

    fun library(): PersonalLibrary = prefs.getString("personal_v1", null)?.let {
        json.decodeFromString<PersonalLibrary>(decrypt(it))
    } ?: PersonalLibrary()

    fun updateLibrary(update: (PersonalLibrary) -> PersonalLibrary): PersonalLibrary = synchronized(libraryLock) {
        val next = update(library())
        check(prefs.edit().putString("personal_v1", encrypt(json.encodeToString(next))).commit())
        next
    }

    fun load(): AppSettings = runCatching {
        prefs.getString("configuration_v3", null)?.let { json.decodeFromString<AppSettings>(decrypt(it)) }
            ?: prefs.getString("configuration_v2", null)?.let { migrateLiveSettings(decrypt(it)) }
            ?: AppSettings(language = prefs.getString("language", "bn-BD").orEmpty())
    }.getOrDefault(AppSettings())

    fun save(settings: AppSettings) {
        val cleaned = settings.normalized()
        cleaned.liveConfigurationError()?.let { throw IllegalArgumentException(it) }
        val encrypted = encrypt(json.encodeToString(cleaned))
        check(prefs.edit().putString("configuration_v3", encrypted).remove("configuration_v2")
            .remove("endpoint").remove("model").remove("api_key").remove("disclosure").remove("on_device").remove("language")
            .commit()) { "সেটিংস সেভ করা যায়নি।" }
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
