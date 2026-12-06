package com.calypsan.listenup.server

import com.calypsan.listenup.server.plugins.clientAddress
import com.calypsan.listenup.server.testing.useIsolatedTestConfig
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.server.application.pluginOrNull
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication

/**
 * Pins `server.trustedProxies` as the full server boots it. The forwarded header is believed only from a peer on
 * the list; the retired `server.trustProxy`, which believed it from anyone, no longer does anything; and a list the
 * server cannot read stops it from starting. Honouring a trusted peer needs a real IP peer, which the test engine
 * lacks: `ClientAddressTest` covers that over a socket.
 */
class TrustedProxiesConfigTest :
    FunSpec({
        test("a forged forwarded-for from a peer that is not a trusted proxy is ignored") {
            testApplication {
                useIsolatedTestConfig()
                probedModule()

                val peer = client.get(PROBE).bodyAsText()
                client.get(PROBE) { header(HttpHeaders.XForwardedFor, "203.0.113.7") }.bodyAsText() shouldBe peer
            }
        }

        test("the retired trustProxy switch no longer trusts the header from anyone") {
            testApplication {
                useIsolatedTestConfig()
                environment { (config as MapApplicationConfig).put("server.trustProxy", "true") }
                probedModule()

                val peer = client.get(PROBE).bodyAsText()
                client.get(PROBE) { header(HttpHeaders.XForwardedFor, "203.0.113.7") }.bodyAsText() shouldBe peer
                application.pluginOrNull(XForwardedHeaders).shouldBeNull()
            }
        }

        test("a trusted proxy list the server cannot read stops it from starting, naming the entry") {
            shouldThrowAny {
                testApplication {
                    useIsolatedTestConfig()
                    environment { (config as MapApplicationConfig).put("server.trustedProxies", "127.0.0.1, banana") }
                    probedModule()
                    client.get(PROBE)
                }
            }.message shouldContain "banana"
        }
    })

private const val PROBE = "/client-address-probe"

private fun ApplicationTestBuilder.probedModule() {
    application {
        module()
        routing { get(PROBE) { call.respondText(call.clientAddress()) } }
    }
}
