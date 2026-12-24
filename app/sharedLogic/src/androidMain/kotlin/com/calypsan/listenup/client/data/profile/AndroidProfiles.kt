package com.calypsan.listenup.client.data.profile

import android.content.Context
import com.calypsan.listenup.client.data.local.images.AndroidStoragePaths
import com.calypsan.listenup.client.di.KoinProfileGraphs
import com.calypsan.listenup.client.di.isBetweenProfiles
import com.calypsan.listenup.client.di.sharedModules
import kotlinx.coroutines.CoroutineScope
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
    private val registry = ProfileRegistry(AndroidStoragePaths(context).filesDir)

    private val switcher =
        ProfileSwitcher(
            registry = registry,
            graphs = KoinProfileGraphs(::start),
            ui =
                object : ProfileUi {
                    override suspend fun leave() {
                        isBetweenProfiles = true
                        screens.leave()
                    }

                    override suspend fun enter() {
                        isBetweenProfiles = false
                        screens.enter()
                    }
                },
            scope = scope,
        )

    /** Opens the profile that was open last. */
    fun openLast() {
        start(registry.open())
    }

    /** Lists a profile called [id] on this device, empty and signed out. */
    fun add(id: String) {
        registry.add(ProfileHome.Own(ProfileId(id)))
    }

    /** Moves the app to the profile called [id], or to the device's first when null. False when it would not open. */
    suspend fun switchTo(id: String?): Boolean =
        switcher.switchTo(id?.let { ProfileHome.Own(ProfileId(it)) } ?: ProfileHome.Original)

    private fun start(home: ProfileHome) = startGraph(sharedModules(home))
}
