package com.handfree.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AppSettings(
    val endpoint: String = "https://api.openai.com/v1",
    val model: String = "gpt-4.1-mini",
    val apiKey: String = "",
    val language: String = "bn-BD",
    val preferOnDevice: Boolean = true,
    val disclosureAccepted: Boolean = false,
) {
    val configured: Boolean get() = apiKey.isNotBlank() && model.isNotBlank() && endpointError(endpoint) == null

    companion object {
        fun endpointError(value: String): String? = runCatching {
            val uri = URI(value.trim())
            if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null || uri.fragment != null || uri.query != null) {
                "https:// দিয়ে শুরু হওয়া API base URL দিন; query বা password যুক্ত করবেন না।"
            } else null
        }.getOrElse { "সঠিক API base URL দিন।" }
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("hand_free_settings", Context.MODE_PRIVATE)

    fun load() = AppSettings(
        endpoint = prefs.getString("endpoint", "https://api.openai.com/v1").orEmpty(),
        model = prefs.getString("model", "gpt-4.1-mini").orEmpty(),
        apiKey = runCatching { decrypt(prefs.getString("api_key", "").orEmpty()) }.getOrDefault(""),
        language = prefs.getString("language", "bn-BD").orEmpty(),
        preferOnDevice = prefs.getBoolean("on_device", true),
        disclosureAccepted = prefs.getBoolean("disclosure", false),
    )

    fun save(settings: AppSettings) {
        require(AppSettings.endpointError(settings.endpoint) == null)
        val encrypted = if (settings.apiKey.isBlank()) "" else encrypt(settings.apiKey.trim())
        check(prefs.edit()
            .putString("endpoint", settings.endpoint.trim().trimEnd('/'))
            .putString("model", settings.model.trim())
            .putString("api_key", encrypted)
            .putString("language", settings.language)
            .putBoolean("on_device", settings.preferOnDevice)
            .putBoolean("disclosure", settings.disclosureAccepted)
            .commit()) { "সেটিংস সেভ করা যায়নি।" }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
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

    companion object { private const val KEY_ALIAS = "hand_free_api_key_v1" }
}
