package com.calypsan.listenup.client.data.remote

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldNotBe
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A server that is there but has stopped answering must be noticed without anybody asking it something. */
class PingingHttpClientTest :
    FunSpec({

        test("a WebSocket ends once its server has gone silent") {
            silentServer { port ->
                pingingHttpClient(pingInterval = 100.milliseconds) { install(WebSockets) }.use { client ->
                    client.endsWithin5Seconds(port) shouldNotBe null
                }
            }
        }
    })

private suspend fun HttpClient.endsWithin5Seconds(port: Int): Unit? {
    val session = webSocketSession("ws://localhost:$port/")
    return withTimeoutOrNull(5.seconds) {
        val _ = session.incoming.receiveCatching()
    }
}

/** Accepts one WebSocket and then never says another word, pongs included. */
private suspend fun silentServer(block: suspend (port: Int) -> Unit) {
    ServerSocket(0).use { server ->
        val accepting =
            CoroutineScope(Dispatchers.IO).launch {
                val socket = server.accept()
                val key =
                    socket
                        .getInputStream()
                        .bufferedReader()
                        .lineSequence()
                        .takeWhile { it.isNotEmpty() }
                        .first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                        .substringAfter(':')
                        .trim()
                val digest = MessageDigest.getInstance("SHA-1").digest((key + WEBSOCKET_GUID).toByteArray())
                val accept = Base64.getEncoder().encodeToString(digest)
                socket.getOutputStream().write(
                    [
                        "HTTP/1.1 101 Switching Protocols",
                        "Upgrade: websocket",
                        "Connection: Upgrade",
                        "Sec-WebSocket-Accept: $accept",
                    ].joinToString(separator = "", postfix = "\r\n") { "$it\r\n" }.toByteArray(),
                )
            }
        try {
            block(server.localPort)
        } finally {
            accepting.cancel()
        }
    }
}

/** RFC 6455 §1.3. */
private const val WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
