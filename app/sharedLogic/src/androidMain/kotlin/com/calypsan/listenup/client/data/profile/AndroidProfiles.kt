package com.calypsan.listenup.client.data.profile

import android.content.Context
import com.calypsan.listenup.client.data.local.images.AndroidStoragePaths
import com.calypsan.listenup.client.data.repository.AndroidNetworkMonitor
import com.calypsan.listenup.client.di.KoinProfileGraphs
import com.calypsan.listenup.client.di.isOutsideLibraries
import com.calypsan.listenup.client.di.sharedModules
import com.calypsan.listenup.client.presentation.profiles.DeviceScreens
import com.calypsan.listenup.core.AndroidSecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.io.files.Path
import org.koin.core.module.Module
import org.koin.dsl.module

/** What the Android app does around a change of profile. */
interface AndroidProfileScreens {
    /** Puts every screen, the player and all else that shows one person's things away. Returns once they are gone. */
    suspend fun leaveLibrary()

    /** Lets go of everything the sign-in screens made from the graph that is about to close, or to become a library. */
    fun leaveSignIn()

    /** Starts everything that runs for as long as someone's library is open. */
    fun enterLibrary()
}

/**
 * The profiles on this device, for the Android process that opens one of them at a time.
 *
 * [startGraph] starts Koin with a profile's shared modules, and nothing that reaches outside the app: the graph may be
 * for the sign-in screens alone. [scope] belongs to the process and runs on the main thread. With [alwaysAsks] every
 * start shows who is listening, even when that can only be one person.
 */
class AndroidProfiles(
    context: Context,
    private val startGraph: (sharedModules: List<Module>) -> Unit,
    private val library: AndroidProfileScreens,
    private val scope: CoroutineScope,
    private val alwaysAsks: Boolean,
) {
    private val deviceDir = AndroidStoragePaths(context).filesDir
    private val registry = ProfileRegistry(deviceDir)

    /** Not the open graph's: that one remembers what it read, and must not answer for anyone else. */
    private val storage = AndroidSecureStorage(context)

    private val device =
        SharedDevice(
            registry = registry,
            graphs = KoinProfileGraphs(::start),
            ui =
                object : ProfileUi {
                    override suspend fun leave() {
                        val wasSignIn = isOutsideLibraries
                        isOutsideLibraries = true
                        if (wasSignIn) library.leaveSignIn() else library.leaveLibrary()
                    }

                    override suspend fun enter(stage: DeviceStage) {
                        if (stage !is DeviceStage.Library) return
                        // The next one to sign in here must not be shown what these screens were left at.
                        library.leaveSignIn()
                        openedLibrary()
                    }
                },
            storage = storage,
            eraser = ProfileEraser(deviceDir, storage, Path(context.getDatabasePath("listenup.db").absolutePath)),
            photos = ProfilePhotos(deviceDir, registry),
            scope = scope,
            openAtStart = registry.atStart(alwaysAsks),
            alwaysAsks = alwaysAsks,
        )

    /** What the app shows about the people here. Outlives every screen, so a change of profile can't lose it. */
    val screens = DeviceScreens(device, AndroidNetworkMonitor(context).onlineFlow, scope)

    /** Opens the only person's library, or none when several share the device: then [screens] asks who is listening. */
    fun start() {
        isOutsideLibraries = true
        registry.atStart(alwaysAsks)?.let { home ->
            start(home)
            openedLibrary()
        }
        val _ = scope.launch { device.tidyUp() }
    }

    private fun openedLibrary() {
        isOutsideLibraries = false
        library.enterLibrary()
    }

    private fun start(home: ProfileHome) = startGraph(sharedModules(home) + module { single { registry } })
}
