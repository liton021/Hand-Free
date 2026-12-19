package com.handfree.app.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LiveTransportTest {
    private val server = MockWebServer()

    @Before fun start() { server.start() }
    @After fun stop() { server.shutdown() }

    @Test fun `connects with ws url sends audio json and receives server messages`() = runBlocking {
        val clientMessage = CompletableDeferred<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"setupComplete":{}}""")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                clientMessage.complete(text)
                webSocket.close(1000, "done")
            }
        }))
        val wsUrl = server.url("/ws").toString().replaceFirst("http://", "ws://")
        val connection = LiveTransport().connect(wsUrl)
        val first = connection.nextEvent()
        assertTrue(first is LiveTransportEvent.Message)
        assertTrue(LiveProtocol.parse((first as LiveTransportEvent.Message).text).setupComplete)
        assertTrue(connection.send(LiveProtocol.realtimeAudio(byteArrayOf(1, 2, 3))))
        val received = withTimeout(5_000) { clientMessage.await() }
        assertTrue(received.contains("\"realtimeInput\""))
        assertTrue(received.contains("\"audio/pcm;rate=16000\""))
        connection.close()
    }
}
