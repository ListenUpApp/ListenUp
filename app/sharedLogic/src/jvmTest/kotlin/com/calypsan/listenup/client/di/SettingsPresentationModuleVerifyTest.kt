package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.data.connection.ConnectionHealthStore
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryPreferences
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PendingOperationRepository
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.download.DownloadFileManager
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.PlaybackStateProvider
import com.calypsan.listenup.client.presentation.sync.ManualSyncRefresh
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [settingsPresentationModule]. Note this module is not purely ViewModels: it also
 * binds `StorageSpaceProvider` to `DownloadFileManagerStorageAdapter`, so that adapter's own
 * dependency is verified here too.
 *
 * The whitelist enumerates dependencies [settingsPresentationModule] pulls in but other modules own:
 *
 *  - [LibraryPreferences] — owned by `settingsModule`.
 *  - [LocalPreferences] — owned by `settingsModule`.
 *  - [UserPreferencesRepository] — owned by `settingsModule`.
 *  - [InstanceRepository] — owned by `connectionModule`.
 *  - [ServerConfig] — owned by `settingsModule`.
 *  - [LogoutUseCase] — owned by `authModule`.
 *  - [HardcoverRepository] — owned by `hardcoverClientModule` (the Settings row's state).
 *  - [PermissionsRepository] — owned by `socialModule` (who may open Categories).
 *  - [UserRepository] — owned by `socialModule` (whether Search in Settings may find the server's settings).
 *  - [BookRepository] — owned by `bookModule` (names the Hardcover books that need a match).
 *  - [ErrorBus] — owned by `appCoreModule`.
 *  - [CoroutineScope] — the `appScope`, owned by `appCoreModule` (Find on Hardcover's Undo outlives the screen).
 *  - [AuthRepository] — owned by `authModule` (the Devices screen's active-session list).
 *  - [PendingOperationRepository] — owned by `clientSyncModule`.
 *  - [SyncRepository] — owned by `clientSyncModule`.
 *  - [ManualSyncRefresh] — owned by `libraryPresentationModule`.
 *  - [ConnectionHealthStore] — owned by `connectionModule`.
 *  - [DownloadRepository] — owned by `downloadModule`.
 *  - [DownloadService] — owned by `downloadModule`.
 *  - [DownloadFileManager] — owned by the platform download module; the adapter this module binds
 *    wraps it to satisfy `StorageSpaceProvider`.
 *  - [PlaybackStateProvider] — owned by each platform's playback module (iOS reads it off its engine).
 *  - [InboxRepository] — owned by `collectionModule` (marks a downloaded book held).
 *  - [AssistantAccessPreference] — owned by `settingsModule` (the "Let assistants use ListenUp" switch).
 */
@OptIn(KoinExperimentalAPI::class)
class SettingsPresentationModuleVerifyTest :
    FunSpec({

        test("settingsPresentationModule wires up against its declared external dependencies") {
            settingsPresentationModule.verify(
                extraTypes =
                    [
                        // Whether the server supports an option.
                        FeatureAvailabilities::class,
                        LibraryPreferences::class,
                        LocalPreferences::class,
                        UserPreferencesRepository::class,
                        UserRepository::class,
                        InstanceRepository::class,
                        ServerConfig::class,
                        LogoutUseCase::class,
                        HardcoverRepository::class,
                        PermissionsRepository::class,
                        BookRepository::class,
                        ErrorBus::class,
                        CoroutineScope::class,
                        AuthRepository::class,
                        PendingOperationRepository::class,
                        SyncRepository::class,
                        ManualSyncRefresh::class,
                        ConnectionHealthStore::class,
                        DownloadRepository::class,
                        DownloadService::class,
                        DownloadFileManager::class,
                        PlaybackStateProvider::class,
                        InboxRepository::class,
                        LocalPreferences::class,
                        NetworkMonitor::class,
                        AssistantAccessPreference::class,
                    ],
            )
        }
    })
