package com.handfree.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.handfree.app.agent.*
import java.io.Closeable
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Gemini sends signed mono PCM16 at 24 kHz. Respect Android's media route and volume. */
internal class LiveAudioOutput : Closeable {
    private var output: AudioTrack? = null
    private fun create(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(24_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24_000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min * 2, 9_600)).setTransferMode(AudioTrack.MODE_STREAM).build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            error("Media playback unavailable")
        }
        return track
    }

    fun write(bytes: ByteArray, offset: Int, size: Int): Int {
        val track = output ?: create().also { output = it }
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        val written = track.write(bytes, offset, size, AudioTrack.WRITE_NON_BLOCKING)
        check(written >= 0) { "AudioTrack rejected PCM" }
        return written
    }

    fun playedFrames() = output?.playbackHeadPosition ?: 0
    fun flush() { output?.let { it.pause(); it.flush() } }
    override fun close() {
        val track = output ?: return
        output = null
        runCatching { track.pause(); track.flush() }
        track.release()
    }
}

internal fun Context.mediaMuted(): Boolean = runCatching {
    val manager = getSystemService(AudioManager::class.java)
    manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || manager.isStreamMute(AudioManager.STREAM_MUSIC)
}.getOrDefault(false)

/** Explicit settings check. A fixed text turn, no microphone, screen, tools, memory or fallback. */
internal suspend fun testLiveVoice(context: Context, route: LiveRoute, voice: String): String = withContext(Dispatchers.IO) {
    if (context.mediaMuted()) return@withContext "মিডিয়া ভলিউম শূন্য। ভলিউম বাড়িয়ে আবার পরীক্ষা করুন।"
    var received = 0
    try {
        withTimeoutOrNull(22_000L) {
            val socket = LiveTransport().openProfile(route)
            try {
                check(socket.send(LiveProtocol.setup(route.model, "Respond aloud in Bengali with just the requested phrase.", voice, 65_000, screenTools = false)))
                var ready = false
                LiveAudioOutput().use { player ->
                    while (true) {
                        val event = socket.nextEvent() as? LiveTransportEvent.Message ?: error("Disconnected")
                        val msg = LiveProtocol.parse(event.text)
                        check(msg.error == null && !msg.invalidAudio && !msg.interrupted && msg.toolCalls.isEmpty())
                        if (msg.setupComplete && !ready) {
                            ready = true
                            check(socket.send(buildJsonObject { putJsonObject("realtimeInput") { put("text", "বলুন: আমি কথা বলতে প্রস্তুত।") } }))
                            continue
                        }
                        check(ready)
                        msg.audio.forEach { chunk ->
                            received += chunk.bytes.size
                            check(received <= 480_000)
                            var offset = 0
                            while (offset < chunk.bytes.size) {
                                ensureActive()
                                val n = player.write(chunk.bytes, offset, minOf(1_920, chunk.bytes.size - offset))
                                if (n == 0) delay(8) else offset += n
                            }
                        }
                        if (msg.turnComplete && msg.interactionStatus != "IN_PROGRESS") break
                    }
                    if (received == 0) "Live সেবা অডিও পাঠায়নি। মডেল ও সেবা পরীক্ষা করুন।" else {
                        while (player.playedFrames() < received / 2) delay(20)
                        "ফোন নমুনাটি বাজিয়েছে। না শুনলে মিডিয়া ভলিউম ও Bluetooth আউটপুট দেখুন।"
                    }
                }
            } finally { socket.cancel() }
        } ?: if (received > 0) "অডিও এসেছে, বাজানো শেষ হয়নি। মিডিয়া আউটপুট পরীক্ষা করুন।" else "সময়ের মধ্যে অডিও আসেনি। সংযোগ দেখুন।"
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) {
        if (received > 0) "অডিও এসেছে, বাজাতে সমস্যা হয়েছে। মিডিয়া আউটপুট পরীক্ষা করুন।"
        else "Live থেকে ব্যবহারযোগ্য অডিও পাওয়া যায়নি। API key, কণ্ঠ, মডেল ও সংযোগ দেখুন।"
    }
}
