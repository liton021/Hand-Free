package com.handfree.app

import android.content.res.AssetManager
import com.handfree.app.agent.LiveConnection
import com.handfree.app.agent.LiveTransportEvent
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString

/** In-process peer for the Android Live loop. No microphone, network or real provider credentials. */
class SimulatedLive(assets: AssetManager) : WebSocket {
    private val events = Channel<LiveTransportEvent>(Channel.UNLIMITED)
    private val results = Channel<Pair<String, String>>(Channel.UNLIMITED)
    private val injected = Channel<ByteArray>(4)
    private val samples = ByteArrayInputStream((0..5).fold(ByteArray(0)) { bytes, speaker ->
        bytes + assets.open("wake-$speaker.pcm").use { it.readBytes() }
    })
    val allowWake = CompletableDeferred<Unit>()
    val setup = CompletableDeferred<String>()
    val audio = CompletableDeferred<String>()
    val frame = CompletableDeferred<String>()
    val closed = CompletableDeferred<Unit>()
    @Volatile var connections = 0
        private set
    @Volatile var setups = 0
        private set
    @Volatile var rejectAudio = false
    @Volatile var queued = 0L
    val audioFrames = MutableStateFlow(0)

    suspend fun read(buffer: ByteArray): Int {
        allowWake.await()
        if (connections == 0 && samples.available() > 0) return samples.read(buffer)
        delay(40)
        buffer.fill(0)
        val extra = injected.tryReceive().getOrNull()
        if (extra != null) extra.copyInto(buffer, endIndex = minOf(extra.size, buffer.size))
        return extra?.size?.coerceAtMost(buffer.size) ?: buffer.size
    }

    fun injectOnset() {
        val pcm = ByteArray(1280)
        repeat(640) { i ->
            val sample = if ((i / 40) % 2 == 0) 6000 else -6000
            pcm[2*i] = sample.toByte(); pcm[2*i+1] = (sample shr 8).toByte()
        }
        repeat(3) { injected.trySend(pcm).getOrThrow() }
    }

    suspend fun connect(url: String, key: String): LiveConnection {
        check(url.startsWith("wss://generativelanguage.googleapis.com/") && key == "fixture-key")
        return open()
    }

    fun open(): LiveConnection {
        connections++
        return LiveConnection(this, events)
    }

    fun fail(status: Int) { events.trySend(LiveTransportEvent.Failed(java.io.IOException("fixture"), status, 30)).getOrThrow() }
    fun disconnect(code: Int) { events.trySend(LiveTransportEvent.Closed(code, "private fixture detail")).getOrThrow() }

    fun receive(json: String) { events.trySend(LiveTransportEvent.Message(json)).getOrThrow() }
    fun speech(type: String) = receive("""{"voiceActivity":{"type":"ACTIVITY_$type"}}""")
    fun transcript(text: String) = receive("""{"serverContent":{"inputTranscription":{"text":"$text"}}}""")
    fun call(id: String, name: String, args: String = "{}") = receive(
        """{"toolCall":{"functionCalls":[{"id":"$id","name":"$name","args":$args}]}}""",
    )
    suspend fun result(id: String): String {
        val next = results.receive()
        check(next.first == id) { "Expected response to $id; received ${next.first}" }
        return next.second
    }

    override fun send(text: String): Boolean {
        val message = Json.parseToJsonElement(text).jsonObject
        if ("setup" in message) { setups++; setup.complete(text) }
        message["realtimeInput"]?.jsonObject?.let { input ->
            input["audio"]?.let {
                if (rejectAudio) return false
                audioFrames.value++
                audio.complete(it.jsonObject.getValue("mimeType").jsonPrimitive.content)
            }
            input["video"]?.let { frame.complete(it.jsonObject.getValue("mimeType").jsonPrimitive.content) }
        }
        message["toolResponse"]?.jsonObject?.get("functionResponses")?.jsonArray?.forEach { value ->
            val response = value.jsonObject
            val id = response.getValue("id").jsonPrimitive.content
            val result = response.getValue("response").jsonObject.getValue("result").jsonPrimitive.content
            results.trySend(id to result).getOrThrow()
        }
        return true
    }

    override fun cancel() { events.close(); closed.complete(Unit) }
    override fun close(code: Int, reason: String?): Boolean { cancel(); return true }
    override fun queueSize() = queued
    override fun request() = Request.Builder().url("https://example.invalid/").build()
    override fun send(bytes: ByteString) = error("Unexpected binary frame")
}
