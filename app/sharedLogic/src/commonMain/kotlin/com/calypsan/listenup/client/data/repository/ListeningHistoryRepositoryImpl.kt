@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.ListenedBookRow
import com.calypsan.listenup.client.data.local.db.ListenedChapterRow
import com.calypsan.listenup.client.data.local.db.ListeningHistoryDao
import com.calypsan.listenup.client.data.local.db.ListeningSpanRow
import com.calypsan.listenup.client.data.local.db.coverPathFor
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.domain.history.BookPlaces
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySpan
import com.calypsan.listenup.client.domain.history.ListeningHistory
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.buildListeningHistory
import com.calypsan.listenup.client.domain.history.dateOf
import com.calypsan.listenup.client.domain.history.listeningTotals
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.signedInUserId
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * [ListeningHistoryRepository] over Room.
 *
 * Any change to the history groups all of it again. That is a fraction of a second for a very long history and not
 * the caller's thread's to spend, so it runs on [groupingDispatcher], and changes that land meanwhile are taken
 * together.
 *
 * @param statsZone the zone listening days are counted in, resolved afresh at each [ticker] beat, as Home's stats are.
 * @param ticker beats often enough that a new day, or a traveller's new zone, is noticed soon after it begins.
 */
internal class ListeningHistoryRepositoryImpl(
    private val dao: ListeningHistoryDao,
    private val chapterDao: ChapterDao,
    private val authSession: AuthSession,
    private val imageStorage: ImageStorage,
    private val deviceInfo: DeviceInfoProvider,
    private val statsZone: Flow<() -> TimeZone>,
    private val clock: Clock = Clock.System,
    private val ticker: Flow<Unit> = midnightPulse(),
    private val groupingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ListeningHistoryRepository {
    override fun observe(bookId: String?): Flow<ListeningHistory> =
        authSession.authState.signedInUserId().flatMapLatest { userId ->
            combine(observeRows(userId, bookId), observeToday()) { rows, today -> rows to today }
                .conflate()
                .map { [rows, today] -> group(rows, today) }
                .flowOn(groupingDispatcher)
        }

    private fun observeRows(
        userId: String?,
        bookId: String?,
    ): Flow<HistoryRows> {
        if (userId == null) return flowOf(HistoryRows(userId = "", spans = [], books = [], chapters = []))
        val [spans, books, chapters] =
            if (bookId == null) {
                Triple(dao.observeSpans(userId), dao.observeBooks(userId), dao.observeChapters(userId))
            } else {
                Triple(dao.observeSpansWith(userId, bookId), dao.observeBook(bookId), dao.observeChaptersOf(bookId))
            }
        return combine(spans, books, chapters) { spanRows, bookRows, chapterRows ->
            HistoryRows(userId = userId, spans = spanRows, books = bookRows, chapters = chapterRows)
        }
    }

    override fun observeTotals(bookId: String): Flow<ListeningTotals?> =
        authSession.authState.signedInUserId().flatMapLatest { userId ->
            if (userId == null) return@flatMapLatest flowOf(null)
            dao
                .observeSpansWith(userId, bookId)
                .conflate()
                .map { spans -> listeningTotals(spans.map { it.toSpan(userId) }).takeIf { it.sittings > 0 } }
                .distinctUntilChanged()
                .flowOn(groupingDispatcher)
        }

    override suspend fun placeIn(
        bookId: String,
        bookMs: Long,
    ): HistoryPlace {
        val chapters =
            chapterDao.getChaptersForBook(BookId(bookId)).map { chapter ->
                chapterAt(
                    title = chapter.title,
                    startTime = chapter.startTime,
                    partTitle = chapter.partTitle,
                    bookTitle = chapter.bookTitle,
                    partOpening = chapter.partOpening,
                )
            }
        return BookPlaces(mapOf(bookId to chapters)).placeIn(bookId, bookMs)
    }

    private fun observeToday(): Flow<Today> =
        combine(statsZone, ticker) { resolveZone, _ ->
            val zone = resolveZone()
            Today(dateOf(clock.now().toEpochMilliseconds(), zone), zone)
        }.distinctUntilChanged()

    private fun group(
        rows: HistoryRows,
        today: Today,
    ): ListeningHistory =
        buildListeningHistory(
            spans = rows.spans.map { it.toSpan(rows.userId) },
            books = rows.books.associate { it.id.value to it.toHistoryBook() },
            places = BookPlaces(rows.chapters.groupBy({ it.bookId.value }, { it.toChapter() })),
            thisDevice = deviceInfo.current(),
            zone = today.zone,
            today = today.date,
        )

    private fun ListenedBookRow.toHistoryBook() =
        HistoryBook.InLibrary(
            bookId = id.value,
            title = title,
            authorName = authorName,
            coverPath = imageStorage.coverPathFor(id, coverDownloadedAt),
            coverHash = coverHash,
            isHeld = isHeld,
        )
}

private data class Today(
    val date: String,
    val zone: TimeZone,
)

private data class HistoryRows(
    val userId: String,
    val spans: List<ListeningSpanRow>,
    val books: List<ListenedBookRow>,
    val chapters: List<ListenedChapterRow>,
)

private fun ListeningSpanRow.toSpan(userId: String) =
    HistorySpan(
        id = id,
        listen = ListenSpan(userId = userId, bookId = bookId, startedAtMs = startedAt, endedAtMs = endedAt),
        startPositionMs = startPositionMs,
        endPositionMs = endPositionMs,
        speed = playbackSpeed,
        deviceLabel = deviceLabel,
    )

private fun ListenedChapterRow.toChapter() =
    chapterAt(
        title = title,
        startTime = startTime,
        partTitle = partTitle,
        bookTitle = bookTitle,
        partOpening = partOpening,
    )

/** Only where a chapter starts, what it is called and what it opens matter here: enough to say which chapter it is. */
private fun chapterAt(
    title: String,
    startTime: Long,
    partTitle: String?,
    bookTitle: String?,
    partOpening: PartOpening,
) = Chapter(
    id = "",
    title = title,
    duration = 0L,
    startTime = startTime,
    partTitle = partTitle,
    bookTitle = bookTitle,
    partOpening = partOpening,
)
