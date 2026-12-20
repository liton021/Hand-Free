package com.handfree.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

class SpeechInputException(val retryable: Boolean, message: String) : Exception(message)

class VoiceInput(context: Context, private val language: String, preferOnDevice: Boolean, requireOnDevice: Boolean = false) {
    private val onDevice = preferOnDevice && Build.VERSION.SDK_INT >= 31 &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    private val recognizer: SpeechRecognizer

    init {
        if (requireOnDevice && !onDevice) {
            throw SpeechInputException(false, "ফোনে on-device recognition পাওয়া যাচ্ছে না।")
        }
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
            throw SpeechInputException(false, "ফোনে speech recognition service নেই। Android-এর voice input service ইনস্টল বা চালু করুন।")
        }
        recognizer = if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
    }

    suspend fun listen(
        onPartial: (String) -> Unit,
        onSpeechEnd: (String) -> Boolean = { false },
    ): String = suspendCancellableCoroutine { continuation ->
        var latestPartial = ""
        var stablePartials = 0
        var decided = false
        continuation.invokeOnCancellation {
            if (Looper.myLooper() == Looper.getMainLooper()) recognizer.cancel()
            else Handler(Looper.getMainLooper()).post { recognizer.cancel() }
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (decided || !continuation.isActive || latestPartial.isBlank()) return
                val accepted = runCatching { onSpeechEnd(latestPartial) }.getOrDefault(false)
                if (accepted && stablePartials >= 2) {
                    decided = true
                    // Finish the old recognizer before the service starts the next listen call.
                    runCatching { recognizer.cancel() }
                    if (continuation.isActive) continuation.resume(latestPartial)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                if (decided || !continuation.isActive) return
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isBlank()) {
                    latestPartial = ""
                    stablePartials = 0
                } else if (partial == latestPartial) {
                    stablePartials++
                } else {
                    latestPartial = partial
                    stablePartials = 1
                }
                onPartial(partial)
            }
            override fun onResults(results: Bundle?) {
                if (decided || !continuation.isActive) return
                decided = true
                continuation.resume(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
            }
            override fun onError(error: Int) {
                if (decided || !continuation.isActive) return
                decided = true
                val retryable = error in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                val message = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "মাইক্রোফোনের অনুমতি দিন।"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ভয়েস সেবায় সংযোগ নেই। ইন্টারনেট দেখুন অথবা on-device recognition ব্যবহার করুন।"
                    12, 13 -> "এই ভাষার voice model নেই। ফোনের ভাষা প্যাক নামান অথবা Settings-এ on-device recognition বন্ধ করুন।"
                    SpeechRecognizer.ERROR_AUDIO -> "মাইক্রোফোন ব্যবহার করা যাচ্ছে না। অন্য রেকর্ডিং অ্যাপ বন্ধ করে চেষ্টা করুন।"
                    else -> "কথা পরিষ্কার শোনা যায়নি। আবার বলুন।"
                }
                continuation.resumeWithException(SpeechInputException(retryable, message))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
        }
        try { recognizer.startListening(intent) }
        catch (_: RuntimeException) {
            if (continuation.isActive) continuation.resumeWithException(SpeechInputException(false, "ভয়েস সেবা চালু করা যায়নি। ফোনের voice input settings দেখুন।"))
        }
    }

    fun close() { recognizer.cancel(); recognizer.destroy() }
}
