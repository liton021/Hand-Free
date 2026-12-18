package com.handfree.app.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

interface SpeechOutput {
    suspend fun speak(text: String)
    fun close()
}

class VoiceOutput(context: Context, private val language: String) : SpeechOutput {
    private val ready = CompletableDeferred<Boolean>()
    private var pending: CompletableDeferred<Unit>? = null
    private val engine = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }

    override suspend fun speak(text: String) {
        if (withTimeoutOrNull(4000) { ready.await() } != true) return
        if (engine.setLanguage(Locale.forLanguageTag(language)) < TextToSpeech.LANG_AVAILABLE) return
        val completed = CompletableDeferred<Unit>()
        pending = completed
        val utteranceId = UUID.randomUUID().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { if (id == utteranceId) completed.complete(Unit) }
            @Deprecated("Platform callback")
            override fun onError(id: String?) { if (id == utteranceId) completed.complete(Unit) }
            override fun onError(id: String?, errorCode: Int) { if (id == utteranceId) completed.complete(Unit) }
        })
        try {
            val status = engine.speak(text.take(1800), TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (status != TextToSpeech.ERROR) withTimeoutOrNull(35_000) { completed.await() }
        } finally {
            engine.stop()
            pending = null
        }
    }

    override fun close() { pending?.complete(Unit); engine.stop(); engine.shutdown() }
}
