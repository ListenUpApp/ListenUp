package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.BookSeriesCrossRef
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.repository.homeRepositoryOf
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.series.ObserveNextInSeriesUseCase
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.realBookRepository
import com.calypsan.listenup.client.test.db.realPlaybackPositionRepository
import com.calypsan.listenup.client.test.db.realReadingOrderRepository
import com.calypsan.listenup.client.test.db.realSeriesRepository
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakeInboxRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.runTest

/** Up next over a real database: every write goes through the repository the app uses. */
internal class UpNextRoomRig(
    val db: ListenUpDatabase,
    private val scope: CoroutineScope,
) {
    private val auth = FakeAuthSession(userId = "me")
    private val seriesRepository = CountingSeriesRepository(realSeriesRepository(db))
    val positions = realPlaybackPositionRepository(db, auth)
    val readingOrders = realReadingOrderRepository(db, auth, scope)
    val books = realBookRepository(db)
    val downloads = FakeDownloadRepository()
    val loadedBook = FakeLoadedBookRepository()

    /** How often the whole library's hierarchy was asked for. */
    val hierarchyReads: Int get() = seriesRepository.hierarchyReads

    /** A pipeline of its own: a shared one may still answer with what was true before the last write. */
    fun freshReading() =
        ObserveFollowedReadingUseCase(
            readingOrderRepository = readingOrders,
            seriesRepository = seriesRepository,
            loadedBookRepository = loadedBook,
            scope = scope,
        )

    val observeFollowedReading = freshReading()
    val observeNextInSeries =
        ObserveNextInSeriesUseCase(books, seriesRepository, FakeInboxRepository(), observeFollowedReading::invoke)

    /** Home's Continue listening shelf, over the same rows. */
    val home =
        homeRepositoryOf(
            bookRepository = books,
            playbackPositionDao = db.playbackPositionDao(),
            downloadRepository = downloads,
            readingOrderParts = readingOrders,
            firstCatchUpRunning = flowOf(false),
        )
    val observeUpNext = upNextOver(observeFollowedReading)

    fun upNextOver(reading: ObserveFollowedReadingUseCase) =
        ObserveUpNextUseCase(reading, books, downloads, homeRepository = home, readingOrderParts = readingOrders)

    suspend fun series(
        id: String,
        parent: String? = null,
    ) = db.seriesDao().upsert(
        SeriesEntity(
            id = SeriesId(id),
            name = id,
            description = null,
            parentId = parent,
            createdAt = Timestamp(0),
            updatedAt = Timestamp(0),
        ),
    )

    suspend fun book(
        id: String,
        series: String,
        sequence: Double? = null,
    ) {
        HeldBookFixture.seedBook(db, id, title = id)
        HeldBookFixture.publish(db, id)
        db.bookSeriesDao().insert(BookSeriesCrossRef(BookId(id), SeriesId(series), sequence))
    }

    suspend fun order(
        id: String,
        series: String,
        vararg books: String,
    ) {
        db.readingOrderDao().upsert(
            ReadingOrderEntity(
                id = id,
                seriesId = series,
                name = id,
                createdBy = "maker",
                revision = 1,
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        books.forEachIndexed { index, book ->
            db.readingOrderBookDao().upsert(
                ReadingOrderBookEntity(
                    readingOrderId = id,
                    bookId = book,
                    syncId = "$id-$book",
                    position = index,
                    createdAt = 1,
                ),
            )
        }
    }

    suspend fun follow(
        series: String,
        order: String?,
    ) {
        val choice = order?.let { ReadingOrderChoice.UserMade(ReadingOrderId(it)) }
        readingOrders.choose(SeriesId(series), choice).shouldBeInstanceOf<AppResult.Success<Unit>>()
    }

    suspend fun finish(
        book: String,
        at: Long = 1_000L,
    ) {
        positions
            .markComplete(BookId(book), startedAt = null, finishedAt = at)
            .shouldBeInstanceOf<AppResult.Success<Unit>>()
    }

    suspend fun listen(
        book: String,
        positionMs: Long = 60_000L,
    ) {
        positions
            .savePlaybackState(BookId(book), PlaybackUpdate.PeriodicUpdate(positionMs, speed = 1f))
            .shouldBeInstanceOf<AppResult.Success<Unit>>()
    }

    /** Hears [book] from [fromMs] to [toMs], in one of its parts when [entry] names it, and leaves it there. */
    suspend fun hear(
        book: String,
        fromMs: Long,
        toMs: Long,
        entry: String? = null,
        at: Long = 1_000L,
    ) {
        db.listeningEventDao().upsert(
            ListeningEventEntity(
                id = "$book-$fromMs-$at",
                userId = "me",
                bookId = book,
                startPositionMs = fromMs,
                endPositionMs = toMs,
                startedAt = at,
                endedAt = at + toMs - fromMs,
                playbackSpeed = 1f,
                tz = "UTC",
                deviceLabel = null,
            ),
        )
        db.playbackPositionDao().save(
            PlaybackPositionEntity(
                bookId = BookId(book),
                positionMs = toMs,
                playbackSpeed = 1f,
                updatedAt = at,
                lastPlayedAt = at,
                readingOrderEntryId = entry,
            ),
        )
    }

    fun load(book: String) {
        loadedBook.loaded.value = LoadedBook.Loaded(book, isPlaying = true, isFinished = false)
    }
}

/** The Cosmere: `ultimate` is final-empire, well, warbreaker, alloy; mistborn holds the first two and the last. */
internal suspend fun UpNextRoomRig.seedCosmere() {
    HeldBookFixture.seedSystemCollections(db)
    series("cosmere")
    series("mistborn", parent = "cosmere")
    ["final-empire", "well", "alloy"].forEachIndexed { index, id -> book(id, "mistborn", sequence = index + 1.0) }
    book("warbreaker", "cosmere")
    order("ultimate", "cosmere", "final-empire", "well", "warbreaker", "alloy")
}

internal fun withUpNextRig(block: suspend UpNextRoomRig.() -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            UpNextRoomRig(db, scope).block()
        } finally {
            db.closeAfterCancelling(scope)
        }
    }

private class CountingSeriesRepository(
    private val real: SeriesRepository,
) : SeriesRepository by real {
    var hierarchyReads = 0
        private set

    override fun observeHierarchy(): Flow<SeriesHierarchy> = real.observeHierarchy().onStart { hierarchyReads++ }
}
