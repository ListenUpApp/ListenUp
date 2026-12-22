package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.HardcoverService
import com.calypsan.listenup.client.data.remote.rpcChannel
import com.calypsan.listenup.client.data.repository.HardcoverRepositoryImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerReachability
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

private const val APP_SCOPE = "appScope"

/**
 * Hardcover connection Koin wiring — the RPC channel and repository for the user's Hardcover
 * account link.
 *
 * External dependencies (owned by other modules):
 *  - [com.calypsan.listenup.client.data.remote.ApiClientFactory] — `networkModule`
 *  - [ServerConfig] — `settingsModule`
 *  - [AuthSession] — `clientAuthModule`
 *  - [ServerReachability] — `clientSyncModule`
 *  - [NetworkMonitor] — the platform's storage module
 *  - [kotlinx.coroutines.CoroutineScope] (named `"appScope"`) — `appCoreModule`
 */
internal val hardcoverClientModule: Module =
    module {
        // HardcoverService RPC channel — connect, disconnect and the live connection watch.
        // Authed (self-healing) by default.
        rpcChannel<HardcoverService>()

        single<HardcoverRepository> {
            HardcoverRepositoryImpl(
                channel = rpcChannel(),
                authState = get<AuthSession>().authState,
                activeUrl = get<ServerConfig>().activeUrl,
                connectionRegained = connectionRegained(serverReachability = get(), networkMonitor = get()),
                scope = get(qualifier = named(APP_SCOPE)),
            )
        }
    }

/** Emits each time the live server connection or the device's network comes back; how they stand at first is no change. */
internal fun connectionRegained(
    serverReachability: ServerReachability,
    networkMonitor: NetworkMonitor,
): Flow<Unit> =
    merge(
        serverReachability.regained,
        networkMonitor.onlineFlow
            .drop(1)
            .filter { online -> online }
            .map { },
    )
