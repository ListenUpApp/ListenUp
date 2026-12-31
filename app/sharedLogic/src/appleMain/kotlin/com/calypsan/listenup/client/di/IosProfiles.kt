package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.originalDatabasePath
import com.calypsan.listenup.client.data.local.images.AppleStoragePaths
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.ProfileEraser
import com.calypsan.listenup.client.data.profile.ProfilePhotos
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.client.data.profile.keptProfileList
import com.calypsan.listenup.client.data.repository.AppleNetworkMonitor
import com.calypsan.listenup.client.download.excludeFromBackup
import com.calypsan.listenup.client.presentation.profiles.DeviceScreens
import com.calypsan.listenup.core.AppleSecureStorage
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.io.files.Path
import org.koin.core.module.Module
import org.koin.dsl.module
import kotlin.experimental.ExperimentalNativeApi

/** Whether this kind of device asks who is listening at every start, even when that can only be one person. */
internal expect val alwaysAsksWhoIsListening: Boolean

/**
 * The profiles on this device, for the iPhone, iPad or Apple TV app that opens one of them at a time.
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
    private val registry by lazy { ProfileRegistry(deviceDir, keptProfileList(deviceDir)) }

    /** Lets the open graph know who else is here. */
    private val everyone by lazy { module { single { registry } } }

    /** Not the open graph's: that one remembers what it read, and must not answer for anyone else. */
    private val storage by lazy { AppleSecureStorage() }

    private val device by lazy {
        SharedDevice(
            registry = registry,
            graphs = KoinProfileGraphs { home -> startProfileGraph(home, [everyone]) },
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
            photos =
                ProfilePhotos(
                    deviceDir = deviceDir,
                    registry = registry,
                    markServerRecoverable = { folder -> val _ = excludeFromBackup(folder.toString()) },
                ),
            scope = scope,
            openAtStart = registry.atStart(alwaysAsksWhoIsListening),
            alwaysAsks = alwaysAsksWhoIsListening,
        )
    }

    /** What the app shows about the people here. Outlives every window, so a change of profile can't lose it. */
    val screens: DeviceScreens by lazy { DeviceScreens(device, AppleNetworkMonitor().onlineFlow, scope) }

    /**
     * Whether launch opened somebody's library. Without one there is no graph, so nothing may ask [KoinHelper] for
     * anything until [requests] says that one has opened.
     */
    var openedAtStart: Boolean = false
        private set

    /**
     * True: put away everything that reads the open graph, which may be the one for signing in. False: show the library
     * that has just opened.
     */
    val requests: Flow<Boolean> = asked.receiveAsFlow()

    /** Swift has done what the last of the [requests] asked. */
    fun requestDone() {
        val _ = answered.trySend(Unit)
    }

    /**
     * Opens the only person's library, or none when several share the device or it always asks: then [screens] asks who
     * is listening.
     */
    internal fun start(additionalModules: List<Module>) {
        registry.atStart(alwaysAsksWhoIsListening)?.let { home ->
            startProfileGraph(home, additionalModules + everyone)
            openedAtStart = true
        }
        val _ = scope.launch { device.tidyUp() }
    }

    private suspend fun ask(leaving: Boolean) {
        asked.send(leaving)
        answered.receive()
    }

    @Suppress("InjectDispatcher") // it closes every graph that could inject one
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main + stopTheApp) }
}
