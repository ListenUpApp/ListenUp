package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ShelfId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AppError
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A [T] that fails loudly on any call: a fake delegates to it (`: T by unexpected()`) and overrides only the members
 * its spec uses, so a function reaching for anything else fails the spec instead of getting a made-up answer.
 */
internal inline fun <reified T : Any> unexpected(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        error("${T::class.java.simpleName}.${method.name} was not expected here")
    } as T

/** The playable search: [playable] is what the index answers, held books already left out. */
internal class FakeSearch(
    var playable: List<SearchHit> = [],
) : SearchRepository by unexpected() {
    val queries = mutableListOf<Pair<String, Int>>()

    override suspend fun searchPlayableBooks(
        query: String,
        limit: Int,
    ): List<SearchHit> {
        queries += query to limit
        return playable.take(limit)
    }
}

/** The books in Room, by id. */
internal class FakeBooks(
    vararg books: BookListItem,
) : BookRepository by unexpected() {
    val byId = books.associateBy { it.id.value }.toMutableMap()

    override suspend fun getBookListItem(id: String): BookListItem? = byId[id]

    override suspend fun getBookListItems(ids: List<String>): List<BookListItem> = ids.mapNotNull(byId::get).reversed()
}

/** Saved positions, by book. */
internal class FakePositions(
    positions: Map<BookId, PlaybackPosition> = emptyMap(),
) : PlaybackPositionRepository by unexpected() {
    val all = MutableStateFlow(positions)

    override fun observeAll(): Flow<Map<BookId, PlaybackPosition>> = all
}

/** Download statuses, by book id. */
internal class FakeDownloads(
    statuses: Map<String, BookDownloadStatus> = emptyMap(),
) : DownloadRepository by unexpected() {
    val all = MutableStateFlow(statuses)

    override fun observeAllStatuses(): Flow<Map<String, BookDownloadStatus>> = all
}

/** Continue Listening: [books] in order, or [failure] when set. */
internal class FakeHome(
    var books: List<ContinueListeningBook> = [],
) : HomeRepository by unexpected() {
    var failure: AppResult.Failure? = null
    val limits = mutableListOf<Int>()

    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> {
        limits += limit
        return failure ?: AppResult.Success(books.take(limit))
    }
}

/** The week's stats, as the repository last emitted them. */
internal class FakeStats(
    week: WeeklyStats = WeeklyStats.empty(),
) : StatsRepository {
    val weekly = MutableStateFlow(week)

    override fun observeWeeklyStats(): Flow<WeeklyStats> = weekly
}

internal fun book(
    id: String,
    title: String = "Book $id",
    authors: List<String> = ["Author"],
    series: BookSeries? = null,
    durationMs: Long = 10_000_000L,
): BookListItem =
    BookListItem(
        id = BookId(id),
        libraryId = LibraryId("lib"),
        folderId = FolderId("folder"),
        title = title,
        authors = authors.mapIndexed { index, name -> BookContributor(id = "a$index", name = name) },
        narrators = [],
        duration = durationMs,
        coverPath = null,
        addedAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
        series = listOfNotNull(series),
    )

internal fun hit(id: String): SearchHit = SearchHit(id = id, type = SearchHitType.BOOK, name = "Book $id")

internal fun position(
    id: String,
    positionMs: Long,
    isFinished: Boolean = false,
): PlaybackPosition =
    PlaybackPosition(
        bookId = id,
        positionMs = positionMs,
        playbackSpeed = 1f,
        hasCustomSpeed = false,
        volumeBoostDb = 0f,
        hasCustomBoost = false,
        measuredGainDb = null,
        updatedAtMs = 0L,
        syncedAtMs = null,
        lastPlayedAtMs = null,
        isFinished = isFinished,
    )

internal fun inProgress(
    id: String,
    positionMs: Long,
    durationMs: Long,
    isDownloaded: Boolean = false,
): ContinueListeningBook =
    ContinueListeningBook(
        bookId = id,
        title = "Book $id",
        authorNames = "Ann Leckie, Becky Chambers",
        narratorNames = null,
        coverPath = null,
        currentPositionMs = positionMs,
        totalDurationMs = durationMs,
        lastPlayedAtMs = 0L,
        isDownloaded = isDownloaded,
    )

/** The signed-in listener, or null when no one is. */
internal class FakeUsers(
    var current: User? = listener("me"),
) : UserRepository by unexpected() {
    override suspend fun getCurrentUser(): User? = current
}

/**
 * The listener's shelves as Room mirrors them, with their books. [addBooksToShelf] adds what isn't there yet and
 * answers how many it added, or [refusal] when set, as the real write does for a held book.
 */
internal class FakeShelves(
    vararg shelves: Shelf,
) : ShelfRepository by unexpected() {
    val mine = MutableStateFlow(shelves.toList())
    val booksOn = mutableMapOf<ShelfId, MutableSet<BookId>>()
    var refusal: AppError? = null
    val writes = mutableListOf<Pair<ShelfId, List<BookId>>>()

    override fun observeMyShelves(userId: String): Flow<List<Shelf>> = mine

    override suspend fun addBooksToShelf(
        shelfId: ShelfId,
        bookIds: List<BookId>,
    ): AppResult<Int> {
        writes += shelfId to bookIds
        refusal?.let { return AppResult.Failure(it) }
        val on = booksOn.getOrPut(shelfId) { mutableSetOf() }
        return AppResult.Success(bookIds.count(on::add))
    }
}

internal fun listener(id: String): User =
    User(
        id = UserId(id),
        email = "$id@example.com",
        displayName = id,
        isAdmin = false,
        createdAtMs = 0L,
        updatedAtMs = 0L,
    )

internal fun shelf(
    id: String,
    name: String = "Shelf $id",
    ownerId: String = "me",
    bookCount: Int = 0,
    isPrivate: Boolean = false,
): Shelf =
    Shelf(
        id = ShelfId(id),
        name = name,
        description = null,
        isPrivate = isPrivate,
        ownerId = ownerId,
        ownerDisplayName = ownerId,
        bookCount = bookCount,
        totalDurationSeconds = 0L,
        createdAtMs = 0L,
        updatedAtMs = 0L,
    )
