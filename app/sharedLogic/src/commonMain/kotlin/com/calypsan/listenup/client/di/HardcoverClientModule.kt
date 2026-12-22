package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.HardcoverService
import com.calypsan.listenup.client.data.remote.rpcChannel
import com.calypsan.listenup.client.data.repository.HardcoverRepositoryImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerReachability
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
                connectionRegained =
                    merge(
                        get<ServerReachability>().regained,
                        // The first item is how things stand, not a change.
                        get<NetworkMonitor>()
                            .onlineFlow
                            .drop(1)
                            .filter { online -> online }
                            .map { },
                    ),
                scope = get(qualifier = named(APP_SCOPE)),
            )
        }
    }
