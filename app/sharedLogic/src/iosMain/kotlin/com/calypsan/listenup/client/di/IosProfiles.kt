package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.originalDatabasePath
import com.calypsan.listenup.client.data.local.images.AppleStoragePaths
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.ProfileEraser
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.core.AppleSecureStorage
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.io.files.Path
import kotlin.experimental.ExperimentalNativeApi

/**
 * The profiles on this device, for the iOS app that opens one of them at a time.
 *
 * Swift owns the screens and the player, so it does its part when asked: it collects [requests] for the life of the
 * process and answers each with [requestDone].
 */
object IosProfiles {
    private val asked = Channel<Boolean>(Channel.UNLIMITED)
    private val answered = Channel<Unit>(Channel.UNLIMITED)

    /** A profile would not close, so nothing is safe to show: log why, then stop. See [SharedDevice]. */
    @OptIn(ExperimentalNativeApi::class)
    private val stopTheApp =
        CoroutineExceptionHandler { context, failure ->
            appCoroutineExceptionHandler.handleException(context, failure)
            terminateWithUnhandledException(failure)
        }

    private val deviceDir by lazy { AppleStoragePaths().filesDir }
    private val registry by lazy { ProfileRegistry(deviceDir) }

    /** Not the open graph's: that one remembers what it read, and must not answer for anyone else. */
    private val storage by lazy { AppleSecureStorage() }

    private val device by lazy {
        SharedDevice(
            registry = registry,
            graphs = KoinProfileGraphs(::startProfileGraph),
            ui =
                object : ProfileUi {
                    override suspend fun leave() {
                        ask(leaving = true)
                        openViewModels.closeAll()
                    }

                    override suspend fun enter(stage: DeviceStage) {
                        if (stage is DeviceStage.Library) ask(leaving = false)
                    }
                },
            storage = storage,
            eraser = ProfileEraser(deviceDir, storage, Path(originalDatabasePath())),
            scope = processScope(),
            openAtStart = registry.last(),
        )
    }

    /** True: put away everything that belongs to the open profile. False: show the profile that has just opened. */
    val requests: Flow<Boolean> = asked.receiveAsFlow()

    /** Swift has done what the last of the [requests] asked. */
    fun requestDone() {
        val _ = answered.trySend(Unit)
    }

    /** Lists a profile called [id] on this device, empty and signed out. */
    fun add(id: String) {
        registry.add(ProfileHome.Own(ProfileId(id)))
    }

    /** Moves the app to the profile called [id], or to the device's first when null. False when it would not open. */
    suspend fun switchTo(id: String?): Boolean =
        device.switchTo(id?.let { ProfileHome.Own(ProfileId(it)) } ?: ProfileHome.Original)

    /** The profile that was open last. */
    internal fun lastOpen(): ProfileHome = registry.last()

    private suspend fun ask(leaving: Boolean) {
        asked.send(leaving)
        answered.receive()
    }

    @Suppress("InjectDispatcher") // it closes every graph that could inject one
    private fun processScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main + stopTheApp)
}
