package com.calypsan.listenup.client.test.db

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.api.ContributorService
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.SeriesService
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ContributorSyncPayload
import com.calypsan.listenup.api.sync.SeriesSyncPayload
import com.calypsan.listenup.client.data.local.db.AudioFileDao
import com.calypsan.listenup.client.data.local.db.BookEntityMapper
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.BookDetailJoinSources
import com.calypsan.listenup.client.data.repository.BookRepositoryImpl
import com.calypsan.listenup.client.data.repository.ContributorRepositoryImpl
import com.calypsan.listenup.client.data.repository.PartMarksOnSave
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.repository.ReadingOrderEdits
import com.calypsan.listenup.client.data.repository.ReadingOrderPartsImpl
import com.calypsan.listenup.client.data.repository.ReadingOrderRepositoryImpl
import com.calypsan.listenup.client.data.repository.SeriesRepositoryImpl
import com.calypsan.listenup.client.data.sync.ClientSyncDomainRegistry
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.PendingOperationSender
import com.calypsan.listenup.client.data.sync.SentPartMarks
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.data.sync.domains.booksDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.GenreRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.MoodRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.client.domain.repository.TagRepository
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.stubImageStorage
import com.calypsan.listenup.core.BookId
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

// Real repositories over Room, for tests of the read path. The observe-flows touch only the DAOs + ImageStorage; every other collaborator (RPC, network,
// API, sync handlers, pending queue) is mocked because the read path never invokes it.

internal fun mockImageStorage(): ImageStorage = mock<ImageStorage> { every { exists(any()) } returns false }

internal fun realBookRepository(
    db: ListenUpDatabase,
    imageStorage: ImageStorage = mockImageStorage(),
): BookRepositoryImpl {
    val transactionRunner = RoomTransactionRunner(db)
    val genreRepository = mock<GenreRepository> { every { observeGenresForBook(any()) } returns MutableStateFlow([]) }
    val tagRepository =
        mock<TagRepository> {
            every { observeTagsForBook(any()) } returns MutableStateFlow([])
        }
    val moodRepository =
        mock<MoodRepository> {
            every { observeMoodsForBook(any()) } returns MutableStateFlow([])
        }
    return BookRepositoryImpl(
        bookDao = db.bookDao(),
        chapterDao = mock<ChapterDao>(),
        audioFileDao = mock<AudioFileDao>(),
        searchDao = db.searchDao(),
        collectionBookDao = db.collectionBookDao(),
        transactionRunner = transactionRunner,
        imageStorage = imageStorage,
        joinSources = BookDetailJoinSources(genreRepository, tagRepository, moodRepository),
        networkMonitor = mock<NetworkMonitor> { every { isOnline() } returns false },
        channel = RpcChannel.forTest(mock<BookService>()),
        bookSyncDomainHandler =
            booksDomain(
                database = db,
                mapper = BookEntityMapper(),
                imageStorage = stubImageStorage(),
            ).toHandler(transactionRunner = transactionRunner, registry = ClientSyncDomainRegistry()),
    )
}

internal fun realSeriesRepository(db: ListenUpDatabase): SeriesRepositoryImpl =
    SeriesRepositoryImpl(
        seriesDao = db.seriesDao(),
        bookDao = db.bookDao(),
        searchDao = db.searchDao(),
        networkMonitor = mock<NetworkMonitor> { every { isOnline() } returns false },
        imageStorage = mockImageStorage(),
        channel = RpcChannel.forTest(mock<SeriesService>()),
        seriesSyncHandler = mock<SyncDomainHandler<SeriesSyncPayload>>(),
    )

internal fun realContributorRepository(db: ListenUpDatabase): ContributorRepositoryImpl =
    ContributorRepositoryImpl(
        contributorDao = db.contributorDao(),
        bookDao = db.bookDao(),
        searchDao = db.searchDao(),
        networkMonitor = mock<NetworkMonitor> { every { isOnline() } returns false },
        imageStorage = mockImageStorage(),
        channel = RpcChannel.forTest(mock<ContributorService>()),
        contributorSyncHandler = mock<SyncDomainHandler<ContributorSyncPayload>>(),
    )

internal fun realPlaybackPositionRepository(
    db: ListenUpDatabase,
    authSession: AuthSession = mock<AuthSession>(),
): PlaybackPositionRepositoryImpl =
    PlaybackPositionRepositoryImpl(
        dao = db.playbackPositionDao(),
        partMarks = partMarksOnSave(db),
        transactionRunner = RoomTransactionRunner(db),
        pendingQueue =
            PendingOperationQueue(
                dao = db.pendingOperationV2Dao(),
                sender = PendingOperationSender { AppResult.Success(Unit) },
            ),
        authSession = authSession,
        serverSupport = FakeServerSupport(),
        deviceInfo = { DeviceInfo(deviceName = "Test phone") },
    )

internal fun realReadingOrderRepository(
    db: ListenUpDatabase,
    authSession: AuthSession,
    appScope: CoroutineScope,
    offlineEditor: OfflineEditor =
        OfflineEditor(
            PendingOperationQueue(db.pendingOperationV2Dao(), PendingOperationSender { AppResult.Success(Unit) }),
            RoomTransactionRunner(db),
            authSession,
        ),
    channel: RpcChannel<ReadingOrderService> = RpcChannel.forTest(mock<ReadingOrderService>()),
    serverSupport: ServerSupport = FakeServerSupport(),
    entryDao: ReadingOrderBookDao = db.readingOrderBookDao(),
    listeningEventDao: ListeningEventDao = db.listeningEventDao(),
    splitOpenSpan: suspend (BookId) -> Unit = {},
): ReadingOrderRepositoryImpl {
    val edits =
        ReadingOrderEdits(
            orderDao = db.readingOrderDao(),
            entryDao = entryDao,
            partDao = db.readingOrderPartDao(),
            collectionBookDao = db.collectionBookDao(),
            offlineEditor = offlineEditor,
            serverSupport = serverSupport,
        )
    return ReadingOrderRepositoryImpl(
        orderDao = db.readingOrderDao(),
        entryDao = entryDao,
        partDao = db.readingOrderPartDao(),
        followDao = db.readingOrderFollowDao(),
        publicProfileDao = db.publicProfileDao(),
        playbackPositionDao = db.playbackPositionDao(),
        offlineEditor = offlineEditor,
        edits = edits,
        parts =
            ReadingOrderPartsImpl(
                edits = edits,
                partDao = db.readingOrderPartDao(),
                markDao = db.readingOrderPartMarkDao(),
                chapterDao = db.chapterDao(),
                bookDao = db.bookDao(),
                playbackPositionDao = db.playbackPositionDao(),
                listeningEventDao = listeningEventDao,
                offlineEditor = offlineEditor,
                serverSupport = serverSupport,
                splitOpenSpan = splitOpenSpan,
            ),
        authSession = authSession,
        channel = channel,
        appScope = appScope,
    )
}

/** What saving a place does to the marks on the parts of its book, on [db]. */
internal fun partMarksOnSave(
    db: ListenUpDatabase,
    sentMarks: SentPartMarks = SentPartMarks(),
) = PartMarksOnSave(
    markDao = db.readingOrderPartMarkDao(),
    partDao = db.readingOrderPartDao(),
    bookDao = db.bookDao(),
    positionDao = db.playbackPositionDao(),
    listeningEventDao = db.listeningEventDao(),
    sentMarks = sentMarks,
)
