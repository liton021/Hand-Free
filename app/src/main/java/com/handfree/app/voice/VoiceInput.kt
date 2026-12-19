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
import com.handfree.app.agent.InstantCommands
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import android.os.SystemClock
import kotlinx.coroutines.suspendCancellableCoroutine

class SpeechInputException(val retryable: Boolean, message: String) : Exception(message)

class VoiceInput(context: Context, private val language: String, preferOnDevice: Boolean) {
    private val onDevice = preferOnDevice && Build.VERSION.SDK_INT >= 31 &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    private val recognizer: SpeechRecognizer

    init {
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
            throw SpeechInputException(false, "ফোনে speech recognition service নেই। Android-এর voice input service ইনস্টল বা চালু করুন।")
        }
        recognizer = if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
    }

    suspend fun listen(onPartial: (String) -> Unit): String = suspendCancellableCoroutine { continuation ->
        var earlyCandidate: String? = null
        var earlyAt = 0L
        var stablePartials = 0
        val earlyHandler = Handler(Looper.getMainLooper())
        var earlyRunnable: Runnable? = null
        fun cancelEarly() {
            earlyRunnable?.let(earlyHandler::removeCallbacks)
            earlyRunnable = null
            earlyCandidate = null
            stablePartials = 0
        }
        continuation.invokeOnCancellation {
            earlyHandler.removeCallbacksAndMessages(null)
            if (Looper.myLooper() == Looper.getMainLooper()) recognizer.cancel()
            else Handler(Looper.getMainLooper()).post { recognizer.cancel() }
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(partialResults: Bundle?) {
                if (!continuation.isActive) return
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                onPartial(partial)
                if (!InstantCommands.canStartEarly(partial)) {
                    cancelEarly()
                    return
                }
                if (earlyCandidate == partial) {
                    stablePartials++
                } else {
                    earlyCandidate = partial
                    earlyAt = SystemClock.elapsedRealtime()
                    stablePartials = 1
                }
                if (stablePartials >= 2 && earlyRunnable == null) {
                    val runnable = Runnable {
                        if (continuation.isActive && earlyCandidate == partial && SystemClock.elapsedRealtime() - earlyAt >= 420) {
                            continuation.resume(partial)
                            recognizer.cancel()
                        }
                    }
                    earlyRunnable = runnable
                    earlyHandler.postDelayed(runnable, 450)
                }
            }
            override fun onResults(results: Bundle?) {
                cancelEarly()
                if (continuation.isActive) continuation.resume(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
            }
            override fun onError(error: Int) {
                cancelEarly()
                if (!continuation.isActive) return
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
