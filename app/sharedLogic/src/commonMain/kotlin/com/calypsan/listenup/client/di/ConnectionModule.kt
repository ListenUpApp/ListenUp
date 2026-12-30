package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.connection.LibraryOriginRecorder
import com.calypsan.listenup.client.data.connection.ServerAtAddress
import com.calypsan.listenup.client.data.connection.FallbackTrust
import com.calypsan.listenup.client.data.connection.ConnectedServerAnswer
import com.calypsan.listenup.client.data.connection.ServerFeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.data.connection.ServerSupportMonitor
import com.calypsan.listenup.client.data.discovery.SharedDiscovery
import com.calypsan.listenup.client.data.remote.InstanceRpcFactory
import com.calypsan.listenup.client.data.remote.KtorInstanceRpcFactory
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.repository.InstanceRepositoryImpl
import com.calypsan.listenup.client.data.repository.ServerRepositoryImpl
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.ServerRepository
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import com.calypsan.listenup.core.ServerUrl
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Koin qualifier for the application-lifetime [kotlinx.coroutines.CoroutineScope]. */
private const val APP_SCOPE = "appScope"

/**
 * Connection-coordination bindings — [InstanceRepository], [ServerRepository],
 * the [RpcCacheInvalidator] sweep, and the [ConnectionCoordinator]
 * that wires them all together at startup.
 */
internal val connectionModule: Module =
    module {
        // InstanceRepository reads server URL directly from SecureStorage to avoid circular
        // dependency (SettingsRepository -> InstanceRepository -> SettingsRepository).
        // The URL is stored before checkServerStatus() is called.
        single<InstanceRpcFactory> { KtorInstanceRpcFactory() }
        single<InstanceRepository> {
            val secureStorage: com.calypsan.listenup.core.SecureStorage = get()
            InstanceRepositoryImpl(
                getServerUrl = {
                    secureStorage.read("server_url")?.let { ServerUrl(it) }
                },
                instanceRpcFactory = get(),
                persistRemoteUrl = { url ->
                    if (url != null) {
                        secureStorage.save("server_remote_url", url)
                    } else {
                        secureStorage.delete("server_remote_url")
                    }
                },
                // Seeds the peer version from the pre-auth ServerInfo probe — see
                // InstanceRepositoryImpl's KDoc. Same eager `get()` cycle analysis as
                // networkModule's ApiClientFactory binding: LocalPreferences has no dependency
                // back on InstanceRepository.
                persistPeerVersion = get<LocalPreferences>()::setPeerServerVersion,
            )
        }

        // Decides whether the advertised remote address may take over from the current one. Reads the
        // connected server id straight from storage for the same reason InstanceRepository reads
        // server_url there: going through ServerConfig would close the cycle.
        single {
            val secureStorage: com.calypsan.listenup.core.SecureStorage = get()
            FallbackTrust(
                probe = get<InstanceRepository>()::verifyServer,
                connectedServerId = { secureStorage.read("connected_server_id") },
            )
        }

        // ServerRepository - maps live mDNS discovery into the server picker list.
        single<ServerRepository> {
            ServerRepositoryImpl(discoveryService = get<SharedDiscovery>().user())
        }

        single { SharedDiscovery(browser = get()) }

        // Aggregates every RemoteCache (RPC factories + the shared ApiClientFactory)
        // so logout / user-switch / server-URL change can drop them all in one sweep.
        // The cache set is assembled automatically via getAll() from every single bound
        // with `binds arrayOf(RemoteCache::class)` — no list to maintain.
        single<RpcCacheInvalidator> {
            com.calypsan.listenup.client.data.remote.DefaultRpcCacheInvalidator(
                caches = getAll(),
            )
        }

        // ConnectionCoordinator — drops all cached connections whenever the active
        // server URL's host:port changes, so every transport follows the new URL on
        // its next reconnect. Started at app launch.
        single(createdAtStart = true) {
            val trust: FallbackTrust = get()
            val koin = getKoin()
            val coordinator =
                com.calypsan.listenup.client.data.connection.ConnectionCoordinator(
                    serverConfig = get(),
                    instanceRepository = get(),
                    discoveryService = get<SharedDiscovery>().user(),
                    networkMonitor = get(),
                    invalidator = get(),
                    scope =
                        get(
                            qualifier =
                                named(APP_SCOPE),
                        ),
                    localNetworkAccess = get(),
                    engineState = get(),
                    isChoosingServer = { koin.get<AuthSession>().authState.value == AuthState.NeedsServerUrl },
                    isAnotherServer = { url -> koin.get<ServerAtAddress>().isAnotherAt(url) },
                    allowsFallback = { candidate, current, fresh ->
                        trust.allows(candidate, current, fresh)
                    },
                )
            coordinator.start()
            coordinator
        }

        single(createdAtStart = true) {
            LibraryOriginRecorder(
                engineState = get(),
                serverConfig = get(),
                instanceRepository = get(),
                scope = get(qualifier = named(APP_SCOPE)),
            ).apply { start() }
        }

        // ServerSupport: what the connected server can do, kept current from app launch.
        single(createdAtStart = true) {
            ServerSupportMonitor(
                store = get(),
                peerVersion = get<LocalPreferences>().peerServerVersion,
                engineState = get(),
                instanceRepository = get(),
                serverConfig = get(),
                scope = get(qualifier = named(APP_SCOPE)),
            ).apply { start() }
        }
        single<ServerSupport> { get<ServerSupportMonitor>() }
        single<ConnectedServerAnswer> { get<ServerSupportMonitor>() }
        single<ServerSupportRefresh> { get<ServerSupportMonitor>() }

        // What the screens say about an option the connected server may not support.
        single<FeatureAvailabilities> { ServerFeatureAvailabilities(store = get(), userRepository = get()) }
    }
