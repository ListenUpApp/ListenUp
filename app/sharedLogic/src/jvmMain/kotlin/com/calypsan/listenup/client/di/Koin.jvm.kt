package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import com.calypsan.listenup.client.data.repository.UngatedLocalNetworkAccess
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.JvmSecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.client.data.discovery.JmDnsDiscoveryService
import com.calypsan.listenup.client.data.discovery.ServerDiscoveryService
import com.calypsan.listenup.client.data.local.images.CommonImageStorage
import com.calypsan.listenup.client.data.local.images.JvmStoragePaths
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.profile.ProfileSecureStorage
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import com.calypsan.listenup.client.data.repository.JvmNetworkMonitor
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.download.DownloadFileManager
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * JVM desktop Koin initialization.
 *
 * Starts Koin with all shared modules plus any additional desktop-specific modules.
 * Called from the desktop application's main entry point.
 *
 * @param additionalModules Platform-specific modules to include (e.g., playback, navigation)
 */
internal actual fun initializeKoin(additionalModules: List<Module>) {
    startKoin {
        modules(sharedModules(ProfileHome.Original) + additionalModules)
    }
}

/**
 * Public JVM accessor for the shared Koin modules.
 *
 * Lives in `jvmMain` (not `commonMain`) so the `List<Module>` return type never reaches the iOS
 * Swift Export surface, where exposing Koin's `Module` type crashes the link. `:app:desktopApp` owns
 * its own `startKoin { … }` and appends its platform modules to this list.
 */
fun jvmSharedModules(): List<Module> = sharedModules(ProfileHome.Original)

/**
 * Public JVM accessor for the shared playback presentation module.
 *
 * Lives in `jvmMain` (not `commonMain`) so the `Module` return type never reaches the iOS Swift
 * Export surface. `:app:desktopApp` appends this to its `startKoin { … }` module list.
 */
fun jvmPlaybackPresentationModule(): Module = playbackPresentationModule

/**
 * Public JVM accessor for the auth Koin module, for the server's end-to-end test fixture.
 *
 * Lives in `jvmMain` (not `commonMain`) so the `Module` return type never reaches the iOS Swift
 * Export surface. `:server`'s `AuthEndToEndFixture` wires this into its own `koinApplication { }`
 * scope with test overrides; it needs the module itself, not a full `startKoin`.
 */
fun clientAuthModuleForTests(): Module = clientAuthModule

/**
 * Public JVM Koin module that binds the internal RPC-transport leaves — `ApiClientFactory` and its
 * peer `RpcAuthRecovery` — for the server's end-to-end fixture.
 *
 * Both types (and `createApiClientFactory`) are `internal` to `:app:sharedLogic` so the Ktor `HttpClient`
 * stays off the Swift Export surface — meaning `:server`'s `AuthEndToEndFixture` can no longer bind
 * them itself. This seam does the binding inside `:app:sharedLogic`, resolving `ServerConfig` /
 * `AuthSession` / `AuthRepository` from the same Koin scope, so the fixture just includes this module.
 * Its signature names no internal type.
 *
 * `RpcAuthRecovery` became a required peer when the auth RPC channels adopted `RpcChannel` (every
 * authed channel's `RpcProxyCache` injects it for handshake-401 refresh-and-retry); it mirrors the
 * production `networkModule` binding, using the same lazy `AuthRepository` seam as `ApiClientFactory`.
 * `ConnectionEvidence` is the third mirrored peer — every channel classifies its unary outcomes
 * into it, so any graph that defines channels must bind it.
 */
fun clientApiClientFactoryTestModule(): Module =
    module {
        single {
            com.calypsan.listenup.client.data.connection
                .ConnectionEvidence()
        }

        single<com.calypsan.listenup.client.data.remote.ApiClientFactory> {
            com.calypsan.listenup.client.data.remote.createApiClientFactory(
                serverConfig = get(),
                authSession = get(),
                refreshAccessToken = {
                    get<com.calypsan.listenup.client.domain.repository.AuthRepository>().refreshAccessToken()
                },
                // Not resolved via `get()`: the minimal `AuthEndToEndFixture` DI scope deliberately
                // omits `appCoreModule` (which owns the `ClientIdentity` binding) — see its comment.
                // Same module (`:app:sharedLogic` jvmMain) can reference the internal object directly.
                clientIdentity = com.calypsan.listenup.client.domain.version.DefaultClientIdentity,
            )
        }

        single<com.calypsan.listenup.client.data.remote.RpcAuthRecovery> {
            com.calypsan.listenup.client.data.remote.RpcAuthRecoveryImpl(
                authSession = get(),
                refreshAccessToken = {
                    get<com.calypsan.listenup.client.domain.repository.AuthRepository>().refreshAccessToken()
                },
                apiClientFactory = get(),
            )
        }
    }

/**
 * JVM desktop discovery module.
 *
 * Uses JmDNS for mDNS/Zeroconf server discovery on the local network.
 */
internal actual val platformDiscoveryModule: Module =
    module {
        single { JmDnsDiscoveryService() } bind ServerDiscoveryService::class
        // Desktop has no local-network privacy gate.
        single<LocalNetworkAccess> { UngatedLocalNetworkAccess }
    }

/**
 * JVM desktop storage module.
 *
 * Provides:
 * - SecureStorage: Encrypted file-based credential storage
 * - StoragePaths: Platform-appropriate app data directories
 * - ImageStorage: Common image storage using JVM paths
 * - NetworkMonitor: Health-check based connectivity detection
 * - DownloadFileManager: Audiobook file management
 */
internal actual val platformStorageModule: Module =
    module {
        single<JvmStoragePaths> { JvmStoragePaths() }

        single<StoragePaths> { get<JvmStoragePaths>() }

        single<SecureStorage> {
            val storagePaths: JvmStoragePaths = get()
            ProfileSecureStorage(
                CachingSecureStorage(JvmSecureStorage(storagePaths.getSecureStoragePath())),
                home = get(),
            )
        }

        single<ImageStorage> {
            CommonImageStorage(get<ProfileStoragePaths>())
        }

        single<NetworkMonitor> {
            val secureStorage: SecureStorage = get()
            JvmNetworkMonitor(
                serverUrlProvider = {
                    // Read server URL from secure storage (same key as SettingsRepository)
                    kotlinx.coroutines.runBlocking {
                        secureStorage.read("server_url")
                    }
                },
            )
        }

        single {
            DownloadFileManager(storagePaths = get<ProfileStoragePaths>())
        }
    }

/**
 * JVM/Desktop device detection module.
 * Always returns Desktop type.
 */
internal actual val platformDeviceModule: Module =
    module {
        single {
            com.calypsan.listenup.client.device
                .DeviceContextProvider()
        }
        single { get<com.calypsan.listenup.client.device.DeviceContextProvider>().detect() }
    }

/**
 * The production shared audio-token authority, built from [koin] exactly as every platform's
 * playback module builds it — for the `:server` end-to-end fixture, which cannot reach the internal
 * recipe. Needs `clientAuthModule` (for the rotation presenter) in [koin].
 */
fun audioTokenProviderForTests(
    koin: org.koin.core.Koin,
): com.calypsan.listenup.client.playback.CachedAudioTokenProvider =
    sharedAudioTokenProvider(authSession = koin.get(), authRepository = koin.get(), presenter = koin.get())
