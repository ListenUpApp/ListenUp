package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.connection.ConnectedServerAnswer
import com.calypsan.listenup.client.data.connection.MatchingServer
import com.calypsan.listenup.client.data.connection.ServerAbilitiesStore
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.ServerSupportRefresh
import com.calypsan.listenup.client.data.repository.UngatedLocalNetworkAccess
import com.calypsan.listenup.client.core.CookieMirroringSecureStorage
import com.calypsan.listenup.client.data.discovery.NoDiscoveryService
import com.calypsan.listenup.client.data.discovery.ServerDiscoveryService
import com.calypsan.listenup.client.data.local.documents.BrowserDocumentStorage
import com.calypsan.listenup.client.data.local.documents.DocumentStorage
import com.calypsan.listenup.client.data.local.images.BrowserImageStorage
import com.calypsan.listenup.client.data.repository.BrowserNetworkMonitor
import com.calypsan.listenup.client.device.DeviceContextProvider
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.download.BrowserDownloadEnqueuer
import com.calypsan.listenup.client.download.DownloadEnqueuer
import com.calypsan.listenup.client.download.DownloadFileManager
import com.calypsan.listenup.core.BrowserSecureStorage
import com.calypsan.listenup.core.SecureStorage
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Browser Koin initialization. Structurally identical to the JVM actual; the graph it starts
 * additionally needs a `Worker` binding for the SQLite web worker, which the consuming
 * application supplies through [additionalModules] — `:app:sharedLogic` ships no worker script.
 */
internal actual fun initializeKoin(additionalModules: List<Module>) {
    startKoin {
        modules(jsSharedModules() + additionalModules)
    }
}

/**
 * Public browser accessor for the shared Koin modules, mirroring `jvmSharedModules()`: the
 * `List<Module>` type stays out of commonMain so it never reaches the iOS Swift Export surface,
 * and `:app:webApp` appends its platform modules (the worker) to this list in its own
 * `startKoin { … }`.
 */
fun jsSharedModules(): List<Module> = sharedModules(ProfileHome.Original) + browserPlaybackModule + browserUploadModule

/**
 * Browser discovery module: binds [NoDiscoveryService] — mDNS does not exist in a browser and
 * never will, but the connection coordinator takes discovery as an input on every platform, so
 * the truthful binding is one that permanently finds nothing. A web client reaches its server
 * by URL — the "Never Stranded" manual fallback the native clients already carry.
 */
internal actual val platformDiscoveryModule: Module =
    module {
        single<ServerDiscoveryService> { NoDiscoveryService() }
        // A browser talks only to its own origin; no local-network privacy gate applies.
        single<LocalNetworkAccess> { UngatedLocalNetworkAccess }
    }

/**
 * Browser storage module. Each binding is a browser decision, documented on its class:
 * [BrowserSecureStorage] (origin-scoped localStorage, read fresh every time because every tab on
 * the origin shares it, plus [CookieMirroringSecureStorage] so the DOM can authenticate cover
 * requests), [BrowserImageStorage] (no local byte cache — the server's blob endpoints plus
 * the browser's HTTP cache are the web cover story), [BrowserNetworkMonitor]
 * (`navigator.onLine`), and the deliberately-throwing [DownloadFileManager] (offline audio in
 * a browser is undesigned; the binding exists so the graph resolves, and any call is loud).
 */
internal actual val platformStorageModule: Module =
    module {
        // The cookie mirror lets the DOM authenticate cover requests. See CookieMirroringSecureStorage
        // for why the DOM needs a credential of its own at all.
        single<SecureStorage> { browserSecureStorage() }

        // Overrides mediaModule's filesystem DocumentStorage — platform modules load last for
        // exactly this. See BrowserDocumentStorage for why the common one cannot run here.
        single<DocumentStorage> { BrowserDocumentStorage() }

        single<ImageStorage> { BrowserImageStorage() }

        single<NetworkMonitor> { BrowserNetworkMonitor() }

        single { DownloadFileManager() }

        // The other half of the download seam. Native clients register their enqueuer from the
        // app module (androidDownloadModule / desktopDownloadModule); the browser has no such
        // module, so its refusal is bound here beside the file manager it belongs with.
        single<DownloadEnqueuer> { BrowserDownloadEnqueuer() }

        // The server serves this client, so the two are always the same version: nothing here is ever too new for it,
        // or not known yet.
        single<ServerAbilitiesStore> { MatchingServer }
        single<ServerSupport> { MatchingServer }
        single<ConnectedServerAnswer> { MatchingServer }
        single<ServerSupportRefresh> { MatchingServer }
    }

/**
 * The credential storage a browser tab holds, built in one place so a probe that simulates a second
 * tab gets exactly what production binds.
 *
 * Deliberately not wrapped in a read cache. `localStorage` is synchronous and shared by every tab on
 * the origin, and refresh tokens rotate on every use: a per-tab copy is a token another tab may
 * already have replaced, which the server answers by signing one of the two tabs out.
 */
internal fun browserSecureStorage(): SecureStorage = CookieMirroringSecureStorage(BrowserSecureStorage())

/**
 * Browser device module: pointer-capability + viewport classification, detected once at startup
 * like every other platform.
 */
internal actual val platformDeviceModule: Module =
    module {
        single { DeviceContextProvider() }
        single { get<DeviceContextProvider>().detect() }
    }
