package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.VerifiedServer
import com.calypsan.listenup.client.data.discovery.DiscoveredServer
import com.calypsan.listenup.client.data.discovery.ServerDiscoveryService
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.test.fake.FakeLocalNetworkAccess
import com.calypsan.listenup.core.ServerUrl
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode.Companion.exactly
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

class ConnectionCoordinatorTest :
    FunSpec({
        class FakeInvalidator : RpcCacheInvalidator {
            /** Full sweeps (incl. streaming client) — the URL/identity-change path. */
            var allCount = 0

            /** Scoped sweeps (sparing streaming client) — the firehose-reconnect path. */
            var requestOnlyCount = 0

            override suspend fun invalidateAll() {
                allCount++
            }

            override suspend fun invalidateRequestCaches() {
                requestOnlyCount++
            }
        }

        val local = "http://192.168.1.10:8080"
        val remote = "https://remote.example.com"

        /** A no-op discovery mock — never finds anything, never expected to be driven. */
        fun idleDiscovery(): ServerDiscoveryService =
            mock {
                every { discover() } returns flowOf([])
                every { startDiscovery() } returns Unit
                every { stopDiscovery() } returns Unit
            }

        /** A fallback gate that admits exactly the addresses the instance repository can reach. */
        fun reachableViaInstance(instance: InstanceRepository): suspend (String, String?, Boolean) -> Boolean =
            { candidate, _, _ -> instance.findReachableUrl([candidate]) == candidate }

        /** Local unreachable, no relocation: the remote is the only candidate left. */
        fun remoteOnlyConfig(): ServerConfig =
            mock<ServerConfig> {
                every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                everySuspend { getActiveUrl() } returns ServerUrl(local)
                everySuspend { getServerUrl() } returns ServerUrl(local)
                everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                everySuspend { getConnectedServerId() } returns null
                everySuspend { setActiveUrl(any()) } returns Unit
            }

        fun onlineNetwork(): NetworkMonitor =
            mock<NetworkMonitor> {
                every { onlineFlow } returns MutableStateFlow(true)
                every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                every { onLocalNetworkFlow } returns MutableStateFlow(true)
                every { isOnline() } returns true
            }

        test("a reachable remote that is a different instance is not made active") {
            val scope = TestScope(StandardTestDispatcher())
            val serverConfig = remoteOnlyConfig()
            val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns null }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = { _, _, _ -> false },
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend(exactly(0)) { serverConfig.setActiveUrl(any()) }
        }

        test("a stranger's server at the home address doesn't hide the way in from outside") {
            for ([isRemoteOurs, expected] in [true to remote, false to local]) {
                val scope = TestScope(StandardTestDispatcher())
                val serverConfig = remoteOnlyConfig()
                val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns local }
                val coordinator =
                    ConnectionCoordinator(
                        serverConfig,
                        instance,
                        idleDiscovery(),
                        onlineNetwork(),
                        FakeInvalidator(),
                        scope,
                        localNetworkAccess = FakeLocalNetworkAccess(),
                        isAnotherServer = { it == local },
                        allowsFallback = { _, _, _ -> isRemoteOurs },
                    )

                scope.launch { coordinator.reevaluate() }
                scope.testScheduler.advanceUntilIdle()

                verifySuspend(exactly(1)) { serverConfig.setActiveUrl(ServerUrl(expected)) }
            }
        }

        test("while somebody chooses a server the address is left alone, and nothing is searched") {
            val scope = TestScope(StandardTestDispatcher())
            val serverConfig = remoteOnlyConfig()
            val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns local }
            val discovery = idleDiscovery()
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discovery,
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    isChoosingServer = { true },
                    allowsFallback = { _, _, _ -> true },
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend(exactly(0)) { serverConfig.setActiveUrl(any()) }
            verifySuspend(exactly(0)) { instance.findReachableUrl(any()) }
            verify(exactly(0)) { discovery.startDiscovery() }
        }

        test("an answer from the server before doesn't put the device back on it once another was chosen") {
            val scope = TestScope(StandardTestDispatcher())
            var chosen = local
            val serverConfig = remoteOnlyConfig()
            everySuspend { serverConfig.getServerUrl() } calls { ServerUrl(chosen) }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } calls {
                        chosen = "http://192.168.1.77:8080"
                        local
                    }
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = { _, _, _ -> true },
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend(exactly(0)) { serverConfig.setActiveUrl(any()) }
        }

        test("a reachable remote that is the same instance is made active") {
            val scope = TestScope(StandardTestDispatcher())
            val serverConfig = remoteOnlyConfig()
            val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns null }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = { _, _, _ -> true },
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(remote)) }
        }

        test("after a failed fallback attempt, an immediate reevaluate activates the remote once it answers") {
            val scope = TestScope(StandardTestDispatcher())
            val serverConfig = remoteOnlyConfig()
            val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns null }
            var remoteAnswers = false
            val trust =
                FallbackTrust(
                    probe = { url ->
                        if (remoteAnswers) {
                            AppResult.Success(
                                VerifiedServer(
                                    serverInfo =
                                        ServerInfo(
                                            name = "ListenUp",
                                            version = "1.0.0",
                                            apiVersion = "v1",
                                            setupRequired = false,
                                            registrationPolicy = RegistrationPolicy.CLOSED,
                                            instanceId = "A",
                                        ),
                                    verifiedUrl = url,
                                ),
                            )
                        } else {
                            AppResult.Failure(TransportError.NetworkUnavailable())
                        }
                    },
                    connectedServerId = { "A" },
                )
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = { candidate, current, fresh -> trust.allows(candidate, current, fresh) },
                )

            // The phone is still switching networks: the request-path fallback probe finds nothing.
            trust.allows(remote, local) shouldBe false
            remoteAnswers = true

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(remote)) }
        }

        test("the local address is never gated") {
            val scope = TestScope(StandardTestDispatcher())
            val serverConfig = remoteOnlyConfig()
            val instance = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns local }
            var gateCalls = 0
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    onlineNetwork(),
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = { _, _, _ ->
                        gateCalls++
                        false
                    },
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(local)) }
            gateCalls shouldBe 0
        }

        test("reevaluate switches to the reachable LAN url") {
            val scope = TestScope(StandardTestDispatcher())
            val online = MutableStateFlow(true)
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getActiveUrl() } returns ServerUrl(local)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } returns local
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns online
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns online.value
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(local)) }
        }

        test("reevaluate prefers reachable LAN, no discovery") {
            val scope = TestScope(StandardTestDispatcher())
            val discoveryService = idleDiscovery()
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl([local]) } returns local
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns MutableStateFlow(true)
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns true
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discoveryService,
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(local)) }
            verify(exactly(0)) { discoveryService.startDiscovery() }
        }

        test("reevaluate relocates via discovery when LAN unreachable") {
            val scope = TestScope(StandardTestDispatcher())
            val staleLocal = "http://old:8080"
            val newLocal = "http://192.168.1.20:8080"
            val discoveryService =
                mock<ServerDiscoveryService> {
                    every { discover() } returns
                        flowOf(
                            [
                                DiscoveredServer(
                                    id = "abc",
                                    name = "s",
                                    host = "192.168.1.20",
                                    port = 8080,
                                    apiVersion = "v1",
                                    serverVersion = "1",
                                ),
                            ],
                        )
                    every { startDiscovery() } returns Unit
                    every { stopDiscovery() } returns Unit
                }
            var localUrl = ServerUrl(staleLocal)
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getServerUrl() } calls { localUrl }
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { getConnectedServerId() } returns "abc"
                    everySuspend { updateLocalUrl(any()) } calls { [url: ServerUrl] -> localUrl = url }
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } calls { [urls: List<String>] ->
                        if (urls == [newLocal]) newLocal else null
                    }
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns MutableStateFlow(true)
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns true
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discoveryService,
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.updateLocalUrl(ServerUrl(newLocal)) }
            verifySuspend { serverConfig.setActiveUrl(ServerUrl(newLocal)) }
            verify { discoveryService.startDiscovery() }
            verify { discoveryService.stopDiscovery() }
        }

        test("reevaluate relocates even when the mDNS resolve takes ~7s (past the old 5s window)") {
            val scope = TestScope(StandardTestDispatcher())
            val staleLocal = "http://old:8080"
            val newLocal = "http://192.168.1.20:8080"
            val discoveryService =
                mock<ServerDiscoveryService> {
                    // The resolved server arrives ~7s in — longer than the old 5s relocate window that
                    // killed it every cycle, within the platform's ~10s resolve timeout. Pre-fix this
                    // relocate timed out and returned null; the moved server was never re-adopted.
                    every { discover() } returns
                        flow {
                            delay(7_000)
                            emit(
                                [
                                    DiscoveredServer(
                                        id = "abc",
                                        name = "s",
                                        host = "192.168.1.20",
                                        port = 8080,
                                        apiVersion = "v1",
                                        serverVersion = "1",
                                    ),
                                ],
                            )
                        }
                    every { startDiscovery() } returns Unit
                    every { stopDiscovery() } returns Unit
                }
            var localUrl = ServerUrl(staleLocal)
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getServerUrl() } calls { localUrl }
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { getConnectedServerId() } returns "abc"
                    everySuspend { updateLocalUrl(any()) } calls { [url: ServerUrl] -> localUrl = url }
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } calls { [urls: List<String>] ->
                        if (urls == [newLocal]) newLocal else null
                    }
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns MutableStateFlow(true)
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns true
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discoveryService,
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.updateLocalUrl(ServerUrl(newLocal)) }
            verifySuspend { serverConfig.setActiveUrl(ServerUrl(newLocal)) }
        }

        test("reevaluate falls back to remote when LAN dead and no anchor") {
            val scope = TestScope(StandardTestDispatcher())
            val staleLocal = "http://old:8080"
            val discoveryService = idleDiscovery()
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getActiveUrl() } returns ServerUrl(staleLocal)
                    everySuspend { getServerUrl() } returns ServerUrl(staleLocal)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { getConnectedServerId() } returns null
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } calls { [urls: List<String>] ->
                        if (urls == [remote]) remote else null
                    }
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns MutableStateFlow(true)
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns true
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discoveryService,
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { serverConfig.setActiveUrl(ServerUrl(remote)) }
        }

        test("reevaluate keeps current when nothing reachable") {
            val scope = TestScope(StandardTestDispatcher())
            val online = MutableStateFlow(true)
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getActiveUrl() } returns ServerUrl(local)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { getConnectedServerId() } returns null
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } returns null
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns online
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns online.value
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()

            verifySuspend(exactly(0)) { serverConfig.setActiveUrl(any()) }
        }

        test("network regain false->true triggers reevaluate") {
            val scope = TestScope(StandardTestDispatcher())
            val online = MutableStateFlow(false)
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getActiveUrl() } returns ServerUrl(local)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } returns local
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns online
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns online.value
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    idleDiscovery(),
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                    allowsFallback = reachableViaInstance(instance),
                )

            coordinator.start()
            scope.testScheduler.advanceUntilIdle()

            online.value = true
            scope.testScheduler.advanceUntilIdle()

            verifySuspend { instance.findReachableUrl(any()) }
        }

        test("a firehose reconnect sweeps stale RPC proxies WITHOUT closing the streaming client, but the initial connect does not") {
            val scope = TestScope(StandardTestDispatcher())
            val online = MutableStateFlow(true)
            val invalidator = FakeInvalidator()
            val engineState = SyncEngineState()
            val serverConfig =
                mock<ServerConfig> {
                    // Host:port never changes — so the URL observer must not be what invalidates here.
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(ServerUrl(local))
                    everySuspend { getActiveUrl() } returns ServerUrl(local)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } returns local
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns online
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns online.value
                }
            ConnectionCoordinator(
                serverConfig,
                instance,
                idleDiscovery(),
                networkMonitor,
                invalidator,
                scope,
                engineState = engineState,
                localNetworkAccess = FakeLocalNetworkAccess(),
                allowsFallback = reachableViaInstance(instance),
            ).start()
            scope.testScheduler.advanceUntilIdle()

            // Initial connect: no stale proxies yet → no sweep.
            engineState.setConnection(ConnectionState.Connected(lastEventId = null))
            scope.testScheduler.advanceUntilIdle()
            invalidator.requestOnlyCount shouldBe 0
            invalidator.allCount shouldBe 0

            // Drop, then reconnect to the same server: the cached proxies are now bound to a dead
            // RpcClient and must be swept so the next RPC call rebinds.
            engineState.setConnection(ConnectionState.Disconnected(reason = "network blip"))
            scope.testScheduler.advanceUntilIdle()
            invalidator.requestOnlyCount shouldBe 0
            invalidator.allCount shouldBe 0

            engineState.setConnection(ConnectionState.Connected(lastEventId = 7L))
            scope.testScheduler.advanceUntilIdle()
            // Reconnect must use the SCOPED sweep — closing the streaming client here would abort the
            // very SSE read whose reconnect triggered this, spinning a self-teardown loop. So the
            // request-only path fires and the full (streaming-closing) path must NOT.
            invalidator.requestOnlyCount shouldBe 1
            invalidator.allCount shouldBe 0
        }

        test("invalidates when the active URL host changes") {
            val scope = TestScope(StandardTestDispatcher())
            val active = MutableStateFlow<ServerUrl?>(ServerUrl(local))
            val online = MutableStateFlow(true)
            val invalidator = FakeInvalidator()
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns active
                    everySuspend { getActiveUrl() } returns ServerUrl(local)
                    everySuspend { getServerUrl() } returns ServerUrl(local)
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } returns local
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns online
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(true)
                    every { onLocalNetworkFlow } returns MutableStateFlow(true)
                    every { isOnline() } returns online.value
                }
            ConnectionCoordinator(
                serverConfig,
                instance,
                idleDiscovery(),
                networkMonitor,
                invalidator,
                scope,
                localNetworkAccess = FakeLocalNetworkAccess(),
                allowsFallback = reachableViaInstance(instance),
            ).start()
            scope.testScheduler.advanceUntilIdle()
            invalidator.allCount shouldBe 0

            active.value = ServerUrl(remote)
            scope.testScheduler.advanceUntilIdle()
            // A genuine host change SHOULD rebuild the streaming client (it must point at the new URL),
            // so the FULL sweep fires here — not the scoped one.
            invalidator.allCount shouldBe 1
            invalidator.requestOnlyCount shouldBe 0
        }

        /**
         * The saved LAN address is dead and the server is discoverable at a new one: the case the
         * background LAN search exists for. Returns the discovery mock, so a test can say whether
         * the search ran, and the config, so it can say where the app ended up.
         */
        suspend fun reevaluateWithMovedServer(
            unmetered: Boolean,
            localNetworkAccess: FakeLocalNetworkAccess,
            onLocalNetwork: Boolean = unmetered,
        ): Pair<ServerDiscoveryService, ServerConfig> {
            val scope = TestScope(StandardTestDispatcher())
            val newLocal = "http://192.168.1.20:8080"
            val discoveryService =
                mock<ServerDiscoveryService> {
                    every { discover() } returns
                        flowOf(
                            [
                                DiscoveredServer(
                                    id = "abc",
                                    name = "s",
                                    host = "192.168.1.20",
                                    port = 8080,
                                    apiVersion = "v1",
                                    serverVersion = "1",
                                ),
                            ],
                        )
                    every { startDiscovery() } returns Unit
                    every { stopDiscovery() } returns Unit
                }
            var localUrl = ServerUrl("http://old:8080")
            val serverConfig =
                mock<ServerConfig> {
                    every { activeUrl } returns MutableStateFlow<ServerUrl?>(null)
                    everySuspend { getActiveUrl() } returns ServerUrl("http://old:8080")
                    everySuspend { getServerUrl() } calls { localUrl }
                    everySuspend { getRemoteUrl() } returns ServerUrl(remote)
                    everySuspend { getConnectedServerId() } returns "abc"
                    everySuspend { updateLocalUrl(any()) } calls { [url: ServerUrl] -> localUrl = url }
                    everySuspend { setActiveUrl(any()) } returns Unit
                }
            val instance =
                mock<InstanceRepository> {
                    everySuspend { findReachableUrl(any()) } calls { [urls: List<String>] ->
                        urls.firstOrNull { it == newLocal || it == remote }
                    }
                }
            val networkMonitor =
                mock<NetworkMonitor> {
                    every { onlineFlow } returns MutableStateFlow(true)
                    every { onUnmeteredNetworkFlow } returns MutableStateFlow(unmetered)
                    every { onLocalNetworkFlow } returns MutableStateFlow(onLocalNetwork)
                    every { isOnline() } returns true
                }
            val coordinator =
                ConnectionCoordinator(
                    serverConfig,
                    instance,
                    discoveryService,
                    networkMonitor,
                    FakeInvalidator(),
                    scope,
                    localNetworkAccess = localNetworkAccess,
                    allowsFallback = reachableViaInstance(instance),
                )
            scope.launch { coordinator.reevaluate() }
            scope.testScheduler.advanceUntilIdle()
            return discoveryService to serverConfig
        }

        test("on cellular the LAN is never searched, and the remote address takes over") {
            val [discovery, config] =
                reevaluateWithMovedServer(unmetered = false, localNetworkAccess = FakeLocalNetworkAccess())

            verify(exactly(0)) { discovery.startDiscovery() }
            verifySuspend { config.setActiveUrl(ServerUrl(remote)) }
        }

        test("without local network access the LAN is never searched, and the remote address takes over") {
            val [discovery, config] =
                reevaluateWithMovedServer(
                    unmetered = true,
                    localNetworkAccess = FakeLocalNetworkAccess(allowed = false),
                )

            verify(exactly(0)) { discovery.startDiscovery() }
            verifySuspend { config.setActiveUrl(ServerUrl(remote)) }
        }

        // Home Wi-Fi with its internet down: Android routes over cellular, so the active network is
        // metered, yet the phone is still on the server's LAN, which is the evening self-hosting is for.
        test("on a local network whose active route is metered, the server is still found at its new address") {
            val [discovery, config] =
                reevaluateWithMovedServer(
                    unmetered = false,
                    onLocalNetwork = true,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                )

            verify { discovery.startDiscovery() }
            verifySuspend { config.setActiveUrl(ServerUrl("http://192.168.1.20:8080")) }
        }

        test("off every local network the LAN is never searched, even on an unmetered route") {
            val [discovery, config] =
                reevaluateWithMovedServer(
                    unmetered = true,
                    onLocalNetwork = false,
                    localNetworkAccess = FakeLocalNetworkAccess(),
                )

            verify(exactly(0)) { discovery.startDiscovery() }
            verifySuspend { config.setActiveUrl(ServerUrl(remote)) }
        }

        test("on Wi-Fi with local network access the server is still found at its new address") {
            val [discovery, config] =
                reevaluateWithMovedServer(unmetered = true, localNetworkAccess = FakeLocalNetworkAccess())

            verify { discovery.startDiscovery() }
            verifySuspend { config.setActiveUrl(ServerUrl("http://192.168.1.20:8080")) }
        }
    })
