package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import androidx.work.WorkManager
import com.calypsan.listenup.client.domain.usecase.series.ObserveNextInSeriesUseCase
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.BookRatingRepository
import com.calypsan.listenup.client.data.local.db.AudioFileDao
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.DownloadDao
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookStore
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.AudioTokenProvider
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayingParts
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Verifies Koin module definitions are correctly configured.
 *
 * This test uses Koin's verify() API to statically check that all constructor
 * dependencies have corresponding definitions. This catches issues like:
 * - Missing interface bindings (e.g., concrete class registered but interface not bound)
 * - Missing dependency definitions
 * - Circular dependencies
 *
 * Note: Platform-specific dependencies (DAOs, APIs, etc.) are declared as extraTypes
 * since they're defined in platform modules that can't be loaded in commonTest.
 */
@OptIn(KoinExperimentalAPI::class)
class KoinModuleVerifyTest :
    FunSpec({
        // Verify voiceModule — the voice intent resolver and its five repository dependencies.
        //
        // Narrow module; the extraTypes list is correspondingly small. Part of the
        // "every leaf module is verified" expansion. All 13 presentation modules now carry
        // their own leaf verify test under jvmTest/.../client/di/; this file keeps only the
        // Android-platform modules, which cannot be constructed on the JVM lane.
        test("verifyVoiceModule") {
            voiceModule.verify(
                extraTypes =
                    [
                        SearchRepository::class,
                        HomeRepository::class,
                        SeriesRepository::class,
                        BookRepository::class,
                        InboxRepository::class,
                    ],
            )
        }

        // Verify [playbackPresentationModule] — the process-lifetime PlaybackControllerActivator. The
        // PlayerViewModel factory lives in playerModule, verified below.
        //
        // `extraTypes` enumerates cross-module dependencies that other Koin modules satisfy.
        test("verifyPlaybackPresentationModule") {
            playbackPresentationModule.verify(
                extraTypes = [PlaybackController::class],
            )
        }

        // Verify [playerModule] — the shared player: the loaded-book repository, the session (created at start),
        // the one sleep timer, the shared sheet state and the PlayerViewModel factory. The engine and the "keeps
        // offline copies" flag come from each platform's playback module; the rest are bound by other modules.
        test("verifyPlayerModule") {
            playerModule.verify(
                extraTypes =
                    [
                        PlayerEngine::class,
                        UserPreferencesRepository::class,
                        SecureStorage::class,
                        // BedtimeSleep's constructor takes the engine's flows, the clock and the zone lookup, all built inline.
                        StateFlow::class,
                        // ObserveNowListening's sign-in and player states, read off the session and the player inline.
                        Flow::class,
                        Clock::class,
                        Function0::class,
                        LoadedBookStore::class,
                        BookRepository::class,
                        DownloadRepository::class,
                        PlaybackPositionRepository::class,
                        PlaybackPrepareRepository::class,
                        ProgressTracker::class,
                        // Which part is playing: read off the tracker inline, not bound on its own.
                        PlayingParts::class,
                        PartsOnRecord::class,
                        HomeRepository::class,
                        BookAvailability::class,
                        FeatureAvailabilities::class,
                        InboxRepository::class,
                        NetworkMonitor::class,
                        ServerReachability::class,
                        ServerSupport::class,
                        AuthSession::class,
                        PlaybackPreferences::class,
                        ContributorRepository::class,
                        DocumentRepository::class,
                        BookRatingRepository::class,
                        ObserveNextInSeriesUseCase::class,
                        UserRepository::class,
                        ErrorBus::class,
                        Boolean::class,
                    ],
            )
        }

        // Verify [androidPlaybackModule] — wires PlaybackProgressReporter and the Android
        // PlaybackManagerImpl. extraTypes covers all cross-module get() targets: DAOs, repos,
        // config, and infrastructure types provided by other modules at runtime.
        test("verifyAndroidPlaybackModule") {
            androidPlaybackModule.verify(
                extraTypes =
                    [
                        ProgressTracker::class,
                        ListeningEventRecorder::class,
                        CoroutineScope::class,
                        ServerConfig::class,
                        PlaybackPreferences::class,
                        LocalPreferences::class,
                        BookDao::class,
                        AudioFileDao::class,
                        ChapterDao::class,
                        ImageStorage::class,
                        AudioTokenProvider::class,
                        DeviceContext::class,
                        DownloadService::class,
                        PlaybackPrepareRepository::class,
                        RpcChannel::class,
                        SyncDomainHandler::class,
                        // The shared audio-token core, now bound here (sharedAudioTokenProvider).
                        com.calypsan.listenup.client.domain.repository.AuthSession::class,
                        com.calypsan.listenup.client.domain.repository.AuthRepository::class,
                        kotlin.time.Clock::class,
                        Function0::class,
                        // The shared player's engine wraps the controller (sharedUI) and the Cast route (sharedUI).
                        PlaybackController::class,
                        com.calypsan.listenup.client.playback.OutputRoute::class,
                        // What a failed start's reason is read from.
                        BookAvailability::class,
                        InboxRepository::class,
                        NetworkMonitor::class,
                        Boolean::class,
                    ],
            )
        }

        // Verify [androidDownloadModule] — wires DownloadFileManager, the book runs (registry, store, run, the
        // transport's scheduler and BookTransfers), DownloadManager (bound to DownloadService),
        // DownloadConstraintObserver (createdAtStart, watches the Wi-Fi-only preference), and
        // AndroidDownloadEnqueuer (bound to DownloadEnqueuer).
        // WorkManager is constructed inline via WorkManager.getInstance(get<Context>()) — it is
        // not a get() target itself, but Context is. CoroutineScope is the app scope, declared in
        // appCoreModule, which this verification does not load.
        test("verifyAndroidDownloadModule") {
            androidDownloadModule.verify(
                extraTypes =
                    [
                        android.content.Context::class,
                        WorkManager::class,
                        DownloadDao::class,
                        com.calypsan.listenup.client.data.local.db.DownloadStopEventDao::class,
                        BookDao::class,
                        AudioFileDao::class,
                        LocalPreferences::class,
                        DownloadRepository::class,
                        TransactionRunner::class,
                        ErrorBus::class,
                        CoroutineScope::class,
                        // The book runs: the downloader and network monitor come from shared modules, and the
                        // notification seam from the app module.
                        com.calypsan.listenup.client.download.AudioFileDownloader::class,
                        com.calypsan.listenup.client.download.DownloadNotifications::class,
                        NetworkMonitor::class,
                        Lazy::class,
                        Function0::class,
                    ],
            )
        }

        // Verify [platformDiscoveryModule] — NsdDiscoveryService bound to ServerDiscoveryService, and
        // AndroidLocalNetworkAccess over the device's LocalNetworkFacts. Only cross-module dependency is
        // Context (provided by androidContext() at startup).
        test("verifyPlatformDiscoveryModule") {
            platformDiscoveryModule.verify(
                extraTypes = [android.content.Context::class],
            )
        }

        // Verify [platformDeviceModule] — DeviceContextProvider (needs Context) and the
        // DeviceContext produced by DeviceContextProvider.detect(). The second single resolves
        // DeviceContextProvider from within the same module, so no additional extraTypes needed.
        test("verifyPlatformDeviceModule") {
            platformDeviceModule.verify(
                extraTypes =
                    [
                        android.content.Context::class,
                        DeviceType::class,
                    ],
            )
        }
    })
