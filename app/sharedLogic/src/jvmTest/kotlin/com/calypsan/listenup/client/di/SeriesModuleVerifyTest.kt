package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.CollectionBookDao
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.data.local.db.SearchDao
import com.calypsan.listenup.client.data.local.db.SeriesDao
import com.calypsan.listenup.client.data.remote.ApiClientFactory
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStagingRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PendingImageUploads
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.ServerSupport
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [seriesModule]. Per the architecture rubric every leaf Koin module is
 * covered by a `module.verify()` test in commonTest. The whitelist enumerates dependencies
 * the series bindings pull in but other modules own:
 *
 *  - [ApiClientFactory] — owned by `networkModule`.
 *  - [ServerConfig] — owned by `settingsModule`.
 *  - [SeriesDao] — owned by `persistenceModule`.
 *  - [BookDao] — owned by `persistenceModule`.
 *  - [SearchDao] — owned by `persistenceModule`.
 *  - [ReadingOrderDao], [ReadingOrderBookDao], [ReadingOrderPartDao], [ReadingOrderPartMarkDao],
 *    [ReadingOrderFollowDao], [PublicProfileDao] — owned by `persistenceModule`.
 *  - [ChapterDao], [ListeningEventDao] — owned by `persistenceModule`.
 *  - [ServerSupport] — owned by `connectionModule`.
 *  - [OfflineEditor] — owned by `clientSyncModule`.
 *  - [AuthSession] — owned by `authModule`.
 *  - [CollectionBookDao] — owned by `persistenceModule`.
 *  - the [RpcChannel] for `SearchService` — owned by `searchModule`; for `ReadingOrderService`, by
 *    `clientSyncModule`.
 *  - [NetworkMonitor] — owned by the platform device module.
 *  - [ImageStorage] — owned by the platform storage module.
 *  - [SyncDomainHandler] (series) — owned by `clientSyncModule`.
 *  - [ImageRepository] — owned by `mediaModule`.
 *  - [ImageStagingRepository] — owned by `mediaModule`.
 *  - [PendingImageUploads] — owned by `mediaModule`.
 *  - [BookRepository] — owned by `bookModule`.
 *  - [InboxRepository] — owned by `collectionModule`.
 *  - [HomeRepository] — owned by `libraryModule`.
 *  - [PlaybackPositionDao] — owned by `persistenceModule`.
 *  - [LoadedBookRepository] — owned by `playerModule`.
 *  - [PlaybackPositionRepository] — owned by `listeningModule`.
 *  - [DownloadRepository] — owned by `mediaModule`.
 *  - [CoroutineScope] (`appScope`) — owned by `appCoreModule`.
 */
@OptIn(KoinExperimentalAPI::class)
class SeriesModuleVerifyTest :
    FunSpec({

        test("seriesModule wires up against its declared external dependencies") {
            seriesModule.verify(
                extraTypes =
                    [
                        SeriesDao::class,
                        BookDao::class,
                        SearchDao::class,
                        ReadingOrderDao::class,
                        ReadingOrderBookDao::class,
                        ReadingOrderFollowDao::class,
                        ReadingOrderPartDao::class,
                        ReadingOrderPartMarkDao::class,
                        ChapterDao::class,
                        ListeningEventDao::class,
                        ServerSupport::class,
                        PublicProfileDao::class,
                        PlaybackPositionDao::class,
                        LoadedBookRepository::class,
                        PlaybackPositionRepository::class,
                        Function0::class, // PartEndingUseCase's clock, which has a default
                        DownloadRepository::class,
                        CollectionBookDao::class,
                        OfflineEditor::class,
                        AuthSession::class,
                        RpcChannel::class,
                        NetworkMonitor::class,
                        ImageStorage::class,
                        SyncDomainHandler::class,
                        ImageRepository::class,
                        ImageStagingRepository::class,
                        PendingImageUploads::class,
                        ApiClientFactory::class,
                        ServerConfig::class,
                        CoroutineScope::class,
                        BookRepository::class,
                        HomeRepository::class,
                        InboxRepository::class,
                    ] + RPC_CHANNEL_INLINE_ARGUMENTS,
            )
        }
    })
