package com.handfree.app.agent

import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

sealed interface LiveTransportEvent {
    data class Message(val text: String) : LiveTransportEvent
    data class Closed(val code: Int, val reason: String) : LiveTransportEvent
    data class Failed(val error: Throwable, val statusCode: Int?) : LiveTransportEvent
}

class LiveConnection internal constructor(
    private val webSocket: WebSocket,
    private val channel: ReceiveChannel<LiveTransportEvent>,
) {
    suspend fun nextEvent(): LiveTransportEvent? = try {
        channel.receive()
    } catch (_: ClosedReceiveChannelException) {
        null
    }
    fun send(message: JsonElement): Boolean = webSocket.send(message.toString())
    fun sendText(text: String): Boolean = webSocket.send(text)
    fun queueSize(): Long = webSocket.queueSize()
    fun close(code: Int = 1000, reason: String = "") { webSocket.close(code, reason) }
    fun cancel() { webSocket.cancel() }
}

class LiveTransport(private val client: OkHttpClient = defaultClient()) {
    suspend fun connect(url: String, googleKey: String? = null): LiveConnection = suspendCancellableCoroutine { continuation ->
        val channel = Channel<LiveTransportEvent>(128)
        val httpUrl = when {
            url.startsWith("wss://") -> "https://" + url.removePrefix("wss://")
            url.startsWith("ws://") -> "http://" + url.removePrefix("ws://")
            else -> url
        }
        val request = Request.Builder().url(httpUrl).apply {
            if (googleKey != null) {
                require(httpUrl == "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
                header("x-goog-api-key", googleKey)
            }
        }.build()
        val webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (continuation.isActive) continuation.resume(LiveConnection(webSocket, channel))
                else webSocket.close(1000, "cancelled")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // Never drop a Stop or a cancellation behind queued audio. Abandon an overloaded socket.
                if (channel.trySend(LiveTransportEvent.Message(text)).isFailure) {
                    channel.cancel()
                    webSocket.cancel()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                onMessage(webSocket, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(code, reason) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                channel.trySend(LiveTransportEvent.Closed(code, reason))
                channel.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (continuation.isActive) continuation.resumeWithException(LiveConnectException(response?.code))
                channel.trySend(LiveTransportEvent.Failed(t, response?.code))
                channel.close()
            }
        })
        continuation.invokeOnCancellation {
            webSocket.cancel()
            channel.cancel()
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

class LiveConnectException(val status: Int?) : Exception("Live WebSocket handshake failed")
