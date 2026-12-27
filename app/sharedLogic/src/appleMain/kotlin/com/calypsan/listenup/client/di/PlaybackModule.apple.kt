package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.device.hardwareIdentifier
import com.calypsan.listenup.client.download.AppleDownloadEnqueuer
import com.calypsan.listenup.client.download.AppleDownloadService
import com.calypsan.listenup.client.download.DownloadEnqueuer
import com.calypsan.listenup.client.download.DownloadFileManager
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.ResumeDataStore
import com.calypsan.listenup.client.download.appleResumeDataDirectory
import com.calypsan.listenup.client.playback.AudioTokenProvider
import com.calypsan.listenup.client.playback.EnginePlaybackStateProvider
import com.calypsan.listenup.client.playback.NativePlayerEngine
import com.calypsan.listenup.client.playback.PlaybackPreparer
import com.calypsan.listenup.client.playback.PlaybackProgressReporter
import com.calypsan.listenup.client.playback.PlaybackStateProvider
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.PlatformUtils
import com.calypsan.listenup.core.appCoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

private const val PLAYBACK_SCOPE = "playbackScope"

/**
 * iOS playback module.
 *
 * The native Swift `PlayerCoordinator` owns playback orchestration; this module
 * provides only the shared-domain seam it consumes:
 * - AudioTokenProvider for authenticated streaming
 * - DownloadService for offline downloads
 * - PlaybackPreparer — stateless playback-preparation pipeline
 * - ProgressTracker — position persistence + server sync
 * - NativePlayerEngine — the shared player's engine, driven by PlayerSession and executed by Swift
 * - PlaybackStateProvider — what is playing, read off that engine
 */
internal val iosPlaybackModule: Module =
    module {
        // Platform capability flag: iOS supports download and playback.
        single(qualifier = named("playbackAvailable")) { true }

        // Playback-scoped coroutine scope. The appCoroutineExceptionHandler keeps an uncaught
        // failure in a fire-and-forget playback launch (e.g. a best-effort background download
        // throwing) from terminating the process on Kotlin/Native — it logs loudly instead.
        single(qualifier = named(PLAYBACK_SCOPE)) {
            CoroutineScope(SupervisorJob() + IODispatcher + appCoroutineExceptionHandler)
        }

        // Device ID for listening events
        single(qualifier = named("deviceId")) {
            platform.UIKit.UIDevice.currentDevice.identifierForVendor
                ?.UUIDString ?: "unknown-device"
        }

        // File manager for downloads
        single { DownloadFileManager(get<ProfileStoragePaths>()) }

        // Audio token provider — shared core; no iOS-specific surface needed
        single<AudioTokenProvider> { sharedAudioTokenProvider() }

        // DownloadEnqueuer seam — iOS no-op (NSURLSession path is W10 carveout)
        single<DownloadEnqueuer> { AppleDownloadEnqueuer() }

        // Download service
        single<DownloadService> {
            AppleDownloadService(
                downloadDao = get(),
                bookDao = get(),
                audioFileDao = get(),
                serverConfig = get(),
                fileManager = get(),
                prepareRepository = get(),
                downloadRepository = get(),
                scope = get(qualifier = named(PLAYBACK_SCOPE)),
                playbackBandwidthCoordinator = get(),
                errorBus = get(),
                localPreferences = get(),
                networkMonitor = get(),
                filesDir = get<ProfileStoragePaths>().filesDir.toString(),
                resumeData = ResumeDataStore(appleResumeDataDirectory(get<ProfileHome>())),
            )
        }

        // Progress tracker — position persistence, wrapped by PlaybackProgressReporter below.
        single {
            ProgressTracker(
                downloadRepository = get(),
                positionRepository = get(),
                scope = get(qualifier = named(PLAYBACK_SCOPE)),
                errorBus = get(),
            )
        }

        // Position reporter — the single playback-session seam consumed by the native Swift
        // PlayerCoordinator (via KotlinProgressReporting). Bound WITH the recorder so iOS
        // listening history is recorded with the account user id and synced to the server.
        single {
            PlaybackProgressReporter(
                progressTracker = get(),
                recorder = get(),
                scope = get(qualifier = named(PLAYBACK_SCOPE)),
                localPreferences = get(),
            )
        }

        // Structured device identity — shared source for auth login + listening history.
        single<DeviceInfoProvider> {
            val clientVersion = get<String>(named("clientVersion"))
            // Detected once by DeviceContextProvider (UIDevice.userInterfaceIdiom) and bound in
            // platformDeviceModule, so an iPad is listed as a tablet rather than a phone.
            val deviceType = get<DeviceContext>().type.wireName
            val system = PlatformUtils.getPlatformName()
            DeviceInfoProvider {
                DeviceInfo(
                    deviceType = deviceType,
                    platform = system,
                    platformVersion = platform.UIKit.UIDevice.currentDevice.systemVersion,
                    clientName = "ListenUp $system",
                    clientVersion = clientVersion,
                    deviceName = platform.UIKit.UIDevice.currentDevice.name,
                    deviceModel = hardwareIdentifier(),
                )
            }
        }

        // Stateless playback-preparation pipeline — consumed directly by PlayerCoordinator
        playbackPreparerSingle(named(PLAYBACK_SCOPE))

        // The shared player's engine (playerModule): Kotlin issues EngineCommands, Swift's PlayerCoordinator
        // executes them on AVAudioEngine and reports back. The sleep timer is playerModule's shared one.
        single(named(OFFLINE_COPIES)) { true }
        // On the player's scope (the main thread), like the session that drives it: its load generation and a dropped
        // book's fresh prepare are touched only there, and Swift reports facts from the main actor.
        // A book whose original the decoder refuses falls back to the server's transcode (prepareTranscoded).
        single {
            val preparer = get<PlaybackPreparer>()
            NativePlayerEngine(
                prepare = { bookId, start -> preparer.prepare(bookId, start) },
                scope = get(named(PLAYER_SCOPE)),
                prepareTranscoded = { bookId, start -> preparer.prepare(bookId, start, forceTranscode = true) },
                parts = get<ProgressTracker>().parts,
            )
        }
        single<PlayerEngine> { get<NativePlayerEngine>() }
        // What is playing, for sign-out and Downloads' delete guard: the book the engine holds (no PlaybackManager here).
        single<PlaybackStateProvider> { EnginePlaybackStateProvider(get<NativePlayerEngine>()) }
    }
