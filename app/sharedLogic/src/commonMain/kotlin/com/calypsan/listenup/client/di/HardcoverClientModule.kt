package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.HardcoverService
import com.calypsan.listenup.client.data.remote.rpcChannel
import com.calypsan.listenup.client.data.repository.HardcoverRepositoryImpl
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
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
                scope = get(qualifier = named(APP_SCOPE)),
            )
        }
    }
