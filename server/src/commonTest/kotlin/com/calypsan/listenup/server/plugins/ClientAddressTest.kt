package com.calypsan.listenup.server.plugins

import com.calypsan.listenup.server.installTrustedProxies
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

/**
 * The per-call wiring over a real socket, on every target: a request from loopback (a tunnel or proxy on the same
 * host, trusted by default) is attributed to the address it forwards; a request that forwards nothing is the peer.
 * The test engine cannot cover this, because its peer is not an IP address.
 */
class ClientAddressTest :
    FunSpec({
        test("a loopback proxy's forwarded client is the client, and a forged prefix is not") {
            val server =
                embeddedServer(CIO, port = 0, host = "127.0.0.1") {
                    installTrustedProxies()
                    routing { get("/probe") { call.respondText(call.clientAddress()) } }
                }.start(wait = false)
            val client = HttpClient(ClientCIO)
            try {
                val port =
                    server.engine
                        .resolvedConnectors()
                        .first()
                        .port
                val url = "http://127.0.0.1:$port/probe"

                client.get(url).bodyAsText() shouldBe "127.0.0.1"
                client.get(url) { header(HttpHeaders.XForwardedFor, "203.0.113.7") }.bodyAsText() shouldBe
                    "203.0.113.7"
                client.get(url) { header(HttpHeaders.XForwardedFor, "1.1.1.1, 203.0.113.7") }.bodyAsText() shouldBe
                    "203.0.113.7"
            } finally {
                client.close()
                server.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
            }
        }
    })
