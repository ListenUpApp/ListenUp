
package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.platformDatabaseModule
import com.calypsan.listenup.client.data.profile.ProfileHome
import org.koin.core.module.Module

/**
 * Platform-specific storage module.
 * Each platform provides SecureStorage implementation via this module.
 */
internal expect val platformStorageModule: Module

/**
 * Platform-specific discovery module.
 * Each platform provides mDNS/Bonjour discovery implementation.
 */
internal expect val platformDiscoveryModule: Module

/**
 * Platform-specific device detection module.
 * Each platform provides DeviceContextProvider implementation.
 */
internal expect val platformDeviceModule: Module

// networkModule is defined in NetworkModule.kt — relocated wholesale to avoid a
// top-level `val networkModule` name collision between this file and that file.

/**
 * All shared modules that should be loaded in both Android and iOS, opening [home]'s storage.
 *
 * Internal because the list is `List<Module>` — exposing Koin's `Module` type on the public
 * surface drags the DI framework (and `ParametersHolder.initialize(MutableList<…>)`) into the
 * Swift Export bridge, which crashes the iOS link. JVM/Android entry points that need to
 * append platform modules reach it through the public accessors in the platform source sets
 * (`androidSharedModules()` in androidMain, `jvmSharedModules()` in jvmMain).
 */
internal fun sharedModules(home: ProfileHome): List<Module> =
    [
        appCoreModule,
        profileModule(home),
        loggingModule,
        settingsModule,
        networkModule,
        persistenceModule,
        connectionModule,
        bookModule,
        contributorModule,
        seriesModule,
        entityModule,
        worldEventModule,
        collectionModule,
        shelfModule,
        genreTagModule,
        notificationClientModule,
        hardcoverClientModule,
        searchModule,
        mediaModule,
        adminModule,
        socialModule,
        listeningModule,
        libraryModule,
        clientSyncModule,
        clientAuthModule,
        voiceModule,
        pushClientModule,
        playerModule,
        // Platform modules load LAST so a platform can override a shared default binding —
        // Koin's later-definition-wins. The concrete case: mediaModule binds the filesystem
        // DocumentStorage, and the browser (which has no filesystem) replaces it. Modules with
        // no overlapping definitions are order-independent, so this reorder changes nothing
        // else.
        platformStorageModule,
        platformDatabaseModule,
        platformDiscoveryModule,
        platformDeviceModule,
    ] + allPresentationModules

/**
 * Platform-specific initialization function.
 * Each platform (Android/iOS) implements this to set up Koin appropriately.
 *
 * Internal because its `List<Module>` signature exposes Koin's `Module` type. Keeping it off the
 * public surface keeps the DI framework out of the Swift Export bridge (where any `MutableList`
 * on the exported API double-emits a stdlib LLVM global and crashes the link). Swift callers use
 * [startDependencyInjection], which exposes no DI-framework types.
 *
 * @param additionalModules Platform-specific modules to include
 */
internal expect fun initializeKoin(additionalModules: List<Module> = [])

/**
 * Public iOS/app entry point: starts dependency injection.
 *
 * Exposes no DI-framework types, so it is safe on the Swift Export surface. Swift's `ListenUpApp`
 * calls this in place of the now-internal [initializeKoin].
 */
fun startDependencyInjection() {
    initializeKoin()
}
