package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfileSecureStorage
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.advanceTimeBy
import com.calypsan.listenup.client.test.fake.AnsweringServer
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.ServerUrl
import app.cash.turbine.test
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ServerSupportMonitorTest :
    FunSpec({
        test("a server that was never reached supports nothing") {
            supportTest {
                ServerFeature.entries.filter(support::supports).shouldBeEmpty()
            }
        }

        test("connecting asks the server, at the active address") {
            supportTest {
                connect()

                support.supports(ServerFeature.DELETE_BOOK) shouldBe true
                support.supports(ServerFeature.BEDTIME) shouldBe false
                server.askedAt shouldContainExactly [ADDRESS]
            }
        }

        test("an upgraded server is noticed on reconnect, and whoever watches is told") {
            supportTest {
                support.observe(ServerFeature.BEDTIME).test {
                    awaitItem() shouldBe false
                    connect()
                    disconnect()
                    server.version = "0.9.21"
                    connect()
                    awaitItem() shouldBe true
                }
            }
        }

        test("another version on any response asks again; the known one doesn't") {
            supportTest {
                connect()
                settings.setPeerServerVersion(version = "0.9.20", api = "v1")
                scope.runCurrent()
                server.askedAt.size shouldBe 1

                server.version = "0.9.21"
                settings.setPeerServerVersion(version = "0.9.21", api = "v1")
                scope.runCurrent()

                server.askedAt.size shouldBe 2
                support.supports(ServerFeature.BEDTIME) shouldBe true
            }
        }

        test("a build with no release yet counts by what it advertises, not by its version") {
            supportTest {
                server.version = "0.9.20"
                server.features = ["bedtime"]
                connect()

                support.supports(ServerFeature.BEDTIME) shouldBe true
                support.supports(ServerFeature.STATS_TIME_ZONE) shouldBe false
            }
        }

        test("the last answer stands after a restart, while the server is out of reach") {
            val storage = InMemorySecureStorage()
            supportTest(storage) { connect() }

            supportTest(storage) {
                server.isUp = false
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe true

                connect()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe true
            }
        }

        test("while the server is slow to answer again, and if it then fails, the known answer stands") {
            supportTest {
                connect()
                disconnect()
                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                server.isUp = false
                support.observe(ServerFeature.DELETE_BOOK).test {
                    awaitItem() shouldBe true
                    connect()
                    answered.complete(Unit)
                    scope.runCurrent()
                    expectNoEvents()
                }
            }
        }

        test("an address the app left before it answered is not believed, and the new one is asked") {
            supportTest {
                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                connect()
                settings.updateLocalUrl(ServerUrl("http://192.168.1.99:8080"))
                server.instanceId = "server-2"
                server.version = "0.9.0"
                answered.complete(Unit)
                scope.runCurrent()

                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
                server.askedAt.last() shouldBe "http://192.168.1.99:8080"
            }
        }

        test("another server starts from nothing, until it answers itself") {
            supportTest {
                connect()
                disconnect()
                server.isUp = false
                settings.setConnectedServerId("server-2")

                support.supports(ServerFeature.DELETE_BOOK) shouldBe false

                server.isUp = true
                server.instanceId = "server-2"
                server.version = "0.9.1"
                connect()
                support.supports(ServerFeature.NOTIFICATIONS) shouldBe true
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
        }

        test("an answer that arrives from the server just left is dropped") {
            supportTest {
                settings.setConnectedServerId("server-2")
                connect()

                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
        }

        test("the same server at a new address keeps its answer") {
            supportTest {
                settings.setConnectedServerId("server-1")
                connect()
                settings.updateLocalUrl(ServerUrl("http://192.168.1.99:8080"))
                settings.setConnectedServerId("server-1")

                support.supports(ServerFeature.DELETE_BOOK) shouldBe true
            }
        }

        test("moving to another server forgets what it could do, after a restart too") {
            val storage = InMemorySecureStorage()
            supportTest(storage) {
                connect()
                settings.setServerUrl(ServerUrl("http://192.168.1.99:8080"))
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
            supportTest(storage) {
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
        }

        test("one person's answer never judges another's server, whoever has the device next") {
            val device = InMemorySecureStorage()
            val annas = ProfileSecureStorage(device, ProfileHome.Original)
            val bens = ProfileSecureStorage(device, ProfileHome.Own(ProfileId("ben")))
            supportTest(annas) {
                settings.setConnectedServerId("server-1")
                connect()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe true
            }
            supportTest(bens) {
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
                // The address is the device's, so moving it moves Anna too.
                settings.setConnectedServerId("server-2")
            }
            supportTest(annas) {
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
        }

        test("a question left open is asked again while connected, with a growing wait") {
            supportTest {
                server.isUp = false
                connect()
                scope.advanceTimeBy(1.minutes)
                server.askedAt.size shouldBe 5

                server.isUp = true
                scope.advanceTimeBy(1.minutes)
                support.supports(ServerFeature.DELETE_BOOK) shouldBe true

                val asked = server.askedAt.size
                scope.advanceTimeBy(60.minutes)
                server.askedAt.size shouldBe asked
            }
        }

        test("out of reach, it doesn't keep asking") {
            supportTest {
                server.isUp = false
                connect()
                disconnect()
                scope.advanceTimeBy(1.minutes)
                val asked = server.askedAt.size

                scope.advanceTimeBy(60.minutes)

                server.askedAt.size shouldBe asked
            }
        }

        test("a tap on a grayed option asks at once") {
            supportTest {
                connect()
                server.version = "0.9.21"

                support.askAgain()
                scope.runCurrent()

                support.supports(ServerFeature.BEDTIME) shouldBe true
            }
        }

        test("an answer counts for the connection it was given on, and for no other") {
            supportTest {
                support.abilities() shouldBe null
                connect()
                support.abilities()?.version shouldBe "0.9.20"
                disconnect()
                support.abilities() shouldBe null

                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                server.version = "0.9.1"
                connect()
                support.abilities() shouldBe null
                support.supports(ServerFeature.DELETE_BOOK) shouldBe true

                answered.complete(Unit)
                scope.runCurrent()
                support.abilities()?.version shouldBe "0.9.1"
            }
        }

        test("once responses carry another version, the answer from before doesn't count") {
            supportTest {
                connect()
                server.answersAfter = CompletableDeferred()

                settings.setPeerServerVersion(version = "0.9.21", api = "v1")
                scope.runCurrent()

                support.abilities() shouldBe null
            }
        }

        test("a server that never says what it supports counts by its version, so nothing waits forever") {
            supportTest {
                server.isUp = false
                connect()
                respondAs("0.9.1")
                support.abilities() shouldBe null

                scope.advanceTimeBy(10.seconds)

                support.abilities()?.version shouldBe "0.9.1"
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
                support.supports(ServerFeature.NOTIFICATIONS) shouldBe true
            }
        }

        test("a version seen before the app reconnected doesn't count: the server may have been updated in between") {
            supportTest {
                server.version = "0.9.21"
                connect()
                respondAs("0.9.21")
                disconnect()

                // Updated to 0.9.22, but no answer says so, nor any response the app can read a version from.
                server.isUp = false
                connect()
                scope.advanceTimeBy(1.hours)

                support.abilities() shouldBe null
            }
        }

        test("a server that lists what it supports is never judged by its version") {
            supportTest {
                server.version = "0.9.22"
                server.features = ["bedtime"]
                connect()
                disconnect()

                server.isUp = false
                connect()
                respondAs("0.9.23")
                scope.advanceTimeBy(1.hours)
                support.abilities() shouldBe null
                support.supports(ServerFeature.BEDTIME) shouldBe true

                server.isUp = true
                server.version = "0.9.23"
                server.features = ["bedtime", "readingOrderParts"]
                scope.advanceTimeBy(5.minutes)
                support.abilities()?.version shouldBe "0.9.23"
            }
        }

        test("counting by version keeps what the server said it can do at that same version") {
            supportTest {
                server.version = "0.9.20"
                server.features = ["bedtime"]
                connect()
                respondAs("0.9.20")
                disconnect()

                server.isUp = false
                connect()
                respondAs("0.9.20")
                scope.advanceTimeBy(10.seconds)

                support.abilities()?.features shouldBe setOf("bedtime")
            }
        }
    })

private const val ADDRESS = "http://192.168.1.10:8080"

/** The real settings store and monitor, against a [server] whose answer each test sets. */
private class SupportRig(
    val scope: TestScope,
    val settings: SettingsRepositoryImpl,
) {
    val server = AnsweringServer()
    private val engine = SyncEngineState()
    private val monitor =
        ServerSupportMonitor(
            store = settings,
            peerVersion = settings.peerServerVersion,
            engineState = engine,
            instanceRepository = server,
            serverConfig = settings,
            scope = scope.backgroundScope,
        )
    val support = monitor

    fun start() {
        monitor.start()
        scope.runCurrent()
    }

    fun connect() = become(ConnectionState.Connected(lastEventId = null))

    /** Any response from the server, which carries its [version]. */
    suspend fun respondAs(version: String) {
        monitor.sawVersion(version)
        settings.setPeerServerVersion(version = version, api = "v1")
        scope.runCurrent()
    }

    fun disconnect() = become(ConnectionState.Disconnected(reason = null))

    private fun become(state: ConnectionState) {
        engine.setConnection(state)
        scope.runCurrent()
    }
}

private fun supportTest(
    storage: SecureStorage = InMemorySecureStorage(),
    body: suspend SupportRig.() -> Unit,
) = runTest {
    storage.save("server_url", ADDRESS)
    val settings =
        SettingsRepositoryImpl(storage, lazyOf(FakeAuthSession()), allowsFallback = { _, _ -> true })
    SupportRig(this, settings).apply { start() }.body()
}
