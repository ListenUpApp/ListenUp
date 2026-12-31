package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.SeriesService
import com.calypsan.listenup.api.sync.SeriesSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.remote.rpcChannel
import com.calypsan.listenup.client.data.repository.PartsOnRecordImpl
import com.calypsan.listenup.client.data.repository.ReadingOrderEdits
import com.calypsan.listenup.client.data.repository.ReadingOrderPartsImpl
import com.calypsan.listenup.client.data.repository.ReadingOrderRepositoryImpl
import com.calypsan.listenup.client.data.repository.SeriesEditRepositoryImpl
import com.calypsan.listenup.client.data.repository.SeriesRepositoryImpl
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesEditRepository
import com.calypsan.listenup.client.domain.usecase.readingorder.ObserveBookOrdersUseCase
import com.calypsan.listenup.client.domain.usecase.readingorder.ObserveFollowedReadingUseCase
import com.calypsan.listenup.client.domain.usecase.readingorder.ObserveUpNextUseCase
import com.calypsan.listenup.client.domain.usecase.readingorder.PartEndingUseCase
import com.calypsan.listenup.client.domain.usecase.series.ObserveNextInSeriesUseCase
import com.calypsan.listenup.client.domain.usecase.series.UpdateSeriesUseCase
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import com.calypsan.listenup.client.playback.PartsOnRecord
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module

private const val APP_SCOPE = "appScope"

/**
 * Series aggregate Koin wiring — RPC proxy, repositories, and use cases for the
 * series domain.
 *
 * External dependencies (owned by other modules):
 *  - [com.calypsan.listenup.client.data.remote.ApiClientFactory] — `networkModule`
 *  - [com.calypsan.listenup.client.domain.repository.ServerConfig] — `settingsModule`
 *  - [com.calypsan.listenup.client.data.local.db.SeriesDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.BookDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.SearchDao] — `persistenceModule`
 *  - the five reading-order DAOs, [com.calypsan.listenup.client.data.local.db.PublicProfileDao] and
 *    [com.calypsan.listenup.client.data.local.db.PlaybackPositionDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.ChapterDao] and
 *    [com.calypsan.listenup.client.data.local.db.ListeningEventDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.domain.repository.ServerSupport] — `connectionModule`
 *  - [com.calypsan.listenup.client.playback.ListeningEventRecorder] — `listeningModule`
 *  - [com.calypsan.listenup.client.domain.repository.LoadedBookRepository] — `playerModule`
 *  - [com.calypsan.listenup.client.domain.repository.DownloadRepository] — `mediaModule`
 *  - [com.calypsan.listenup.client.domain.repository.AuthSession] — `authModule`
 *  - [com.calypsan.listenup.client.data.local.db.CollectionBookDao] — `persistenceModule`
 *  - the [com.calypsan.listenup.api.ReadingOrderService] `RpcChannel` — `clientSyncModule`
 *  - the [com.calypsan.listenup.api.SearchService] `RpcChannel` — `searchModule`
 *  - [com.calypsan.listenup.client.domain.repository.NetworkMonitor] — platform device module
 *  - [com.calypsan.listenup.client.domain.repository.ImageStorage] — platform storage module
 *  - [com.calypsan.listenup.client.data.sync.domains.seriesDomain] — `clientSyncModule`
 *  - [kotlinx.coroutines.CoroutineScope] (named `"appScope"`) — `appCoreModule`
 *  - [com.calypsan.listenup.client.domain.repository.ImageRepository] — `mediaModule`
 *  - [com.calypsan.listenup.client.domain.repository.ImageStagingRepository] — `mediaModule`
 */
internal val seriesModule: Module =
    module {
        // SeriesService RPC channel — kotlinx.rpc dispatch for SeriesService (cache-miss fetch and
        // series edits). Authed (self-healing) by default; joins the RpcCacheInvalidator sweep.
        rpcChannel<SeriesService>()

        // SeriesRepository for domain-layer series queries including search
        single<com.calypsan.listenup.client.domain.repository.SeriesRepository> {
            SeriesRepositoryImpl(
                seriesDao = get(),
                bookDao = get(),
                searchDao = get(),
                networkMonitor = get(),
                imageStorage = get(),
                channel = rpcChannel(),
                seriesSyncHandler =
                    get<SyncDomainHandler<SeriesSyncPayload>>(named(SyncDomains.SERIES.name)),
            )
        }

        // SeriesEditRepository — offline-first via OfflineEditor (Books-C1, Offline-Edit-Sync Phase 2).
        single<SeriesEditRepository> {
            SeriesEditRepositoryImpl(
                channel = rpcChannel(),
                seriesDao = get(),
                offlineEditor = get(),
            )
        }

        single {
            ReadingOrderEdits(
                orderDao = get(),
                entryDao = get(),
                partDao = get(),
                collectionBookDao = get(),
                offlineEditor = get(),
                serverSupport = get(),
            )
        }

        single<ReadingOrderParts> {
            ReadingOrderPartsImpl(
                edits = get(),
                partDao = get(),
                markDao = get(),
                chapterDao = get(),
                bookDao = get(),
                playbackPositionDao = get(),
                listeningEventDao = get(),
                offlineEditor = get(),
                serverSupport = get(),
                splitOpenSpan = { bookId -> get<ListeningEventRecorder>().splitSpan(bookId.value) },
            )
        }

        // The same parts for the player, which starts them.
        single<PartsOnRecord> {
            PartsOnRecordImpl(
                partDao = get(),
                markDao = get(),
                bookDao = get(),
                playbackPositionDao = get(),
                listeningEventDao = get(),
            )
        }

        // ReadingOrderRepository — the orders made for a series, and which one the reader follows.
        single<ReadingOrderRepository> {
            ReadingOrderRepositoryImpl(
                orderDao = get(),
                entryDao = get(),
                partDao = get(),
                followDao = get(),
                publicProfileDao = get(),
                playbackPositionDao = get(),
                offlineEditor = get(),
                edits = get(),
                parts = get(),
                authSession = get(),
                channel = rpcChannel(),
                appScope = get(qualifier = named(APP_SCOPE)),
            )
        }

        // One for the app: Home's Up next and every "next book" share its pipeline.
        single {
            ObserveFollowedReadingUseCase(
                readingOrderRepository = get(),
                seriesRepository = get(),
                loadedBookRepository = get(),
                scope = get(qualifier = named(APP_SCOPE)),
            )
        }
        factory {
            ObserveUpNextUseCase(
                observeFollowedReading = get(),
                bookRepository = get(),
                downloadRepository = get(),
                homeRepository = get(),
                readingOrderParts = get(),
            )
        }

        factory {
            PartEndingUseCase(
                readingOrders = get(),
                observeFollowedReading = get(),
                positions = get(),
            )
        }

        factory { ObserveBookOrdersUseCase(readingOrderRepository = get(), seriesRepository = get()) }

        // Series use cases
        factory {
            ObserveNextInSeriesUseCase(
                bookRepository = get(),
                seriesRepository = get(),
                inboxRepository = get(),
                observeFollowedReading = get<ObserveFollowedReadingUseCase>()::invoke,
            )
        }
        factory {
            UpdateSeriesUseCase(
                seriesEditRepository = get(),
                imageRepository = get(),
                imageStagingRepository = get(),
                pendingImageUploads = get(),
            )
        }
    }
