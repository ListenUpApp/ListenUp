package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.VerifiedServer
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

        test("signing out forgets the answer, after a restart too") {
            val storage = InMemorySecureStorage()
            supportTest(storage) {
                connect()
                settings.forgetServerAbilities()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
            supportTest(storage) {
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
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

        test("disconnecting from the server forgets what it could do, after a restart too") {
            val storage = InMemorySecureStorage()
            supportTest(storage) {
                connect()
                settings.disconnectFromServer()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
            }
            supportTest(storage) {
                settings.initializeLocalPreferences()
                support.supports(ServerFeature.DELETE_BOOK) shouldBe false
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

    fun disconnect() = become(ConnectionState.Disconnected(reason = null))

    private fun become(state: ConnectionState) {
        engine.setConnection(state)
        scope.runCurrent()
    }
}

private class AnsweringServer : InstanceRepository {
    var isUp = true
    var answersAfter: CompletableDeferred<Unit>? = null
    var instanceId = "server-1"
    var version = "0.9.20"
    var features: Set<String> = []
    val askedAt = mutableListOf<String>()

    override suspend fun verifyServer(baseUrl: String): AppResult<VerifiedServer> {
        askedAt += baseUrl
        val info =
            ServerInfo(
                name = "ListenUp",
                version = version,
                apiVersion = "v1",
                setupRequired = false,
                instanceId = instanceId,
                features = features,
            )
        answersAfter?.await()
        if (!isUp) return AppResult.Failure(TransportError.NetworkUnavailable(debugInfo = "down"))
        return AppResult.Success(VerifiedServer(serverInfo = info, verifiedUrl = baseUrl))
    }

    override suspend fun getServerInfo(forceRefresh: Boolean): AppResult<ServerInfo> = error("asks at the local address only")

    override suspend fun findReachableUrl(urls: List<String>): String? = error("not used")
}

private fun supportTest(
    storage: InMemorySecureStorage = InMemorySecureStorage(),
    body: suspend SupportRig.() -> Unit,
) = runTest {
    storage.save("server_url", ADDRESS)
    val settings =
        SettingsRepositoryImpl(storage, lazyOf(FakeAuthSession()), allowsFallback = { _, _ -> true })
    SupportRig(this, settings).apply { start() }.body()
}
