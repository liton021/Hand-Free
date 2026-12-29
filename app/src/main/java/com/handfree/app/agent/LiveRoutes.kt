package com.handfree.app.agent

import com.handfree.app.data.AppSettings
import java.net.URI
import kotlinx.serialization.Serializable

const val GOOGLE_LIVE = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

/** One independently authorized BidiGenerateContent endpoint/model, never a chat URL. */
@Serializable
data class LiveRoute(
    val endpoint: String = "",
    val key: String = "",
    val model: String = "gemini-4-live",
    val timeoutSeconds: Int = 12,
    val authorized: Boolean = false,
    val frames: Boolean = false,
    val screen: Boolean = true,
    val handoff: Boolean = false,
    val header: String = "x-goog-api-key",
    val tested: Boolean = false,
) {
    val url: String get() = canonical(endpoint)
    val host: String get() = runCatching { URI(url).host }.getOrNull().orEmpty()
    override fun toString() = "LiveRoute($host)"

    fun error(): String? = when {
        host.isBlank() -> "Live-এর HTTPS base URL বা সম্পূর্ণ WSS ঠিকানা দিন।"
        key.isBlank() || key.any { it.code !in 33..126 } -> "এই সংযোগের নিজস্ব API key দিন।"
        model.length > 128 || !model.matches(Regex("[A-Za-z0-9_.-]+")) -> "Live model ID পরীক্ষা করুন।"
        timeoutSeconds !in 3..30 -> "সময়সীমা ৩–৩০ সেকেন্ড দিন।"
        header !in setOf("Authorization", "x-goog-api-key") -> "অনুমোদিত header বেছে নিন।"
        !authorized -> "ডেটা শেয়ারের অনুমতি দিন অথবা সংযোগটি সরান।"
        else -> null
    }

    companion object {
        fun canonical(value: String): String {
            val uri = URI(value.trim())
            require(uri.scheme in setOf("https", "wss") && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.port in -1..65535 && uri.port != 0 && uri.query == null && uri.fragment == null &&
                uri.rawPath.matches(Regex("[A-Za-z0-9_./-]*")) && !uri.rawPath.contains(".."))
            val base = uri.rawPath.trimEnd('/')
            require(!base.endsWith("/chat/completions") && !base.endsWith("/responses"))
            val path = if (uri.scheme == "wss" && base.isNotEmpty()) base else
                base.removeSuffix("/v1beta") + URI(GOOGLE_LIVE).path
            return "wss://${uri.rawAuthority}$path"
        }
    }
}

fun AppSettings.routes(): List<LiveRoute> {
    val google = LiveRoute(GOOGLE_LIVE, googleLiveKey, liveModel, authorized = true, frames = liveScreenFrames, tested = true)
    return if (customFirst && liveRoutes.isNotEmpty()) liveRoutes + listOfNotNull(google.takeIf { it.key.isNotBlank() })
        else listOf(google) + liveRoutes
}

/** Cold connection on route switch. Never transfer a resumption handle or retry a write. */
class LiveRouter(private val profiles: List<LiveRoute>) {
    private val unavailableUntil = mutableMapOf<Int, Long>()
    private var index = 0
    val current get() = profiles[index]
    fun next(now: Long, cooldownSeconds: Long = 60): Boolean {
        unavailableUntil[index] = now + cooldownSeconds.coerceIn(1, 86_400) * 1000
        val eligible = profiles.indices.firstOrNull { it != index && profiles[it].authorized && profiles[it].tested &&
            (unavailableUntil[it] ?: 0L) <= now } ?: return false
        index = eligible
        return true
    }
}
