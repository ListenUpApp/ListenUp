package com.calypsan.listenup.client.data.profile

import android.content.Context
import com.calypsan.listenup.client.data.local.images.AndroidStoragePaths
import com.calypsan.listenup.client.di.KoinProfileGraphs
import com.calypsan.listenup.client.di.isBetweenProfiles
import com.calypsan.listenup.client.di.sharedModules
import com.calypsan.listenup.core.AndroidSecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.io.files.Path
import org.koin.core.module.Module

/** What the Android app does around a change of profile. */
interface AndroidProfileScreens {
    /** Puts every screen, the player and all else that shows one person's things away. Returns once they are gone. */
    suspend fun leave()

    /** Shows the app again, if it was showing. */
    suspend fun enter()
}

/**
 * The profiles on this device, for the Android process that opens one of them at a time.
 *
 * [startGraph] starts Koin with a profile's shared modules and everything that runs for as long as that profile is
 * open. [scope] belongs to the process and runs on the main thread.
 */
class AndroidProfiles(
    context: Context,
    private val startGraph: (sharedModules: List<Module>) -> Unit,
    screens: AndroidProfileScreens,
    scope: CoroutineScope,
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
                        isBetweenProfiles = true
                        screens.leave()
                    }

                    override suspend fun enter(stage: DeviceStage) {
                        if (stage !is DeviceStage.Library) return
                        isBetweenProfiles = false
                        screens.enter()
                    }
                },
            storage = storage,
            eraser = ProfileEraser(deviceDir, storage, Path(context.getDatabasePath("listenup.db").absolutePath)),
            scope = scope,
            openAtStart = registry.last(),
        )

    /** Opens the profile that was open last. */
    fun openLast() {
        start(registry.last())
    }

    /** Lists a profile called [id] on this device, empty and signed out. */
    fun add(id: String) {
        registry.add(ProfileHome.Own(ProfileId(id)))
    }

    /** Moves the app to the profile called [id], or to the device's first when null. False when it would not open. */
    suspend fun switchTo(id: String?): Boolean =
        device.switchTo(id?.let { ProfileHome.Own(ProfileId(it)) } ?: ProfileHome.Original)

    private fun start(home: ProfileHome) = startGraph(sharedModules(home))
}
