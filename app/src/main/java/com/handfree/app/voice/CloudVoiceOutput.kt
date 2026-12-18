package com.handfree.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.handfree.app.agent.ProviderException
import com.handfree.app.data.AppSettings
import com.handfree.app.data.ModelRole
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class CloudVoiceOutput(
    private val context: Context,
    private val settings: AppSettings,
    private val onWarning: (String) -> Unit,
) : SpeechOutput {
    private val synthesizer = CloudSpeechSynthesizer(settings.resolved(ModelRole.Speech), settings.voice)
    private var player: MediaPlayer? = null
    private var fallback: VoiceOutput? = null
    private var warned = false

    override suspend fun speak(text: String) {
        if (text.isBlank()) return
        var temporaryAudio: File? = null
        try {
            val audio = synthesizer.synthesize(text)
            val file = withContext(Dispatchers.IO) {
                File.createTempFile("hand-free-speech-", if (audio.mimeType.contains("wav")) ".wav" else ".audio", context.cacheDir).also {
                    temporaryAudio = it
                    it.writeBytes(audio.bytes)
                }
            }
            withTimeout(100_000) { play(file) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!warned) {
                warned = true
                onWarning(if (settings.deviceVoiceFallback) "ক্লাউড কণ্ঠ পাওয়া যায়নি। ফোনের TTS দিয়ে উত্তর শোনাচ্ছি; কণ্ঠের API ও model দেখুন।"
                    else "ক্লাউড কণ্ঠ পাওয়া যায়নি। উত্তর স্ক্রিনে দেখুন এবং কণ্ঠের API সেটিংস ঠিক করুন।")
            }
            if (settings.deviceVoiceFallback) {
                val device = fallback ?: VoiceOutput(context, settings.language).also { fallback = it }
                device.speak(text)
            }
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temporaryAudio?.delete() }; Unit }
    }

    private suspend fun play(file: File) = suspendCancellableCoroutine<Unit> { continuation ->
        val media = MediaPlayer()
        player = media
        fun release() {
            if (player === media) player = null
            runCatching { media.release() }
        }
        continuation.invokeOnCancellation { release() }
        media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        media.setOnPreparedListener { if (continuation.isActive) it.start() else release() }
        media.setOnCompletionListener { release(); if (continuation.isActive) continuation.resume(Unit) }
        media.setOnErrorListener { _, _, _ ->
            release()
            if (continuation.isActive) continuation.resumeWithException(ProviderException("তৈরি কণ্ঠ বাজানো যায়নি।"))
            true
        }
        try { media.setDataSource(file.absolutePath); media.prepareAsync() }
        catch (_: Exception) {
            release()
            if (continuation.isActive) continuation.resumeWithException(ProviderException("তৈরি কণ্ঠ বাজানো যায়নি।"))
        }
    }

    override fun close() { player?.release(); player = null; fallback?.close(); fallback = null }
}
