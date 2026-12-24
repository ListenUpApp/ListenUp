package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.discovery.ServerDiscoveryService
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.SecureStorage
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify
import kotlin.time.TimeSource

/**
 * Leaf verify for [connectionModule]. Per the architecture rubric every leaf
 * Koin module is covered by a `module.verify()` test in commonTest.
 *
 * The whitelist enumerates dependencies the connection bindings pull in but
 * other modules own:
 *
 *  - [SecureStorage] — owned by `platformStorageModule`. Read directly by the
 *    `InstanceRepository` binding to avoid a circular dep via `SettingsRepository`.
 *  - [ServerConfig] — owned by `settingsModule`. Used by `ConnectionCoordinator`
 *    to observe URL changes and by `InstanceRepository` to read the current URL.
 *  - [NetworkMonitor] — owned by `platformDeviceModule`. `ConnectionCoordinator`
 *    listens for network-regain events to re-evaluate the active connection.
 *  - [ServerDiscoveryService] — owned by `platformDiscoveryModule`. Both
 *    `ServerRepository` and `ConnectionCoordinator` depend on it.
 *  - [CoroutineScope] — provided by `appCoreModule` under the `appScope` qualifier.
 *    Listed so verify can resolve the named qualifier reference in `ConnectionCoordinator`.
 *  - [com.calypsan.listenup.client.data.remote.RemoteCache] (via `getAll()`) — every
 *    `RemoteCache` binding is registered across multiple modules; `getAll()` in
 *    `RpcCacheInvalidator` collects them all at runtime without an explicit whitelist here.
 *  - [LocalPreferences] — owned by `settingsModule`. `InstanceRepository`'s `persistPeerVersion`
 *    seam persists the peer server's version from the pre-auth `ServerInfo` probe there.
 *  - [ServerAbilitiesStore] and [SyncEngineState] — owned by `settingsModule` and `clientSyncModule`.
 *    `ServerSupportMonitor` keeps the server's answer in the one and re-asks on the other's reconnects.
 */
@OptIn(KoinExperimentalAPI::class)
class ConnectionModuleVerifyTest :
    FunSpec({

        test("connectionModule wires up against its declared external dependencies") {
            connectionModule.verify(
                extraTypes =
                    [
                        // Who can update the server, for what a screen says about an unsupported option.
                        UserRepository::class,
                        SecureStorage::class,
                        ServerConfig::class,
                        NetworkMonitor::class,
                        ServerDiscoveryService::class,
                        CoroutineScope::class,
                        LocalPreferences::class,
                        ServerAbilitiesStore::class,
                        SyncEngineState::class,
                        // ServerSupportMonitor's peer version; the module takes it from LocalPreferences.
                        StateFlow::class,
                        // FallbackTrust's probe / connectedServerId / clock and the coordinator's
                        // allowsFallback are function and time-source seams, not Koin definitions.
                        Function1::class,
                        Function2::class,
                        Function3::class,
                        Function4::class,
                        TimeSource::class,
                    ],
            )
        }
    })
