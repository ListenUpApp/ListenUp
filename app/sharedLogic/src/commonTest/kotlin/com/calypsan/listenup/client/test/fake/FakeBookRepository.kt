package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.TierLabels
import com.calypsan.listenup.client.domain.model.BookMatchRecord
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DiscoveryBook
import com.calypsan.listenup.client.domain.repository.DiscoveryPick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * In-memory fake of [BookRepository]. Backed by a [MutableStateFlow] of the book list
 * so `observeBookListItems()` emits on every `setBooks` call; chapters live in a parallel map.
 *
 * [refreshCount] is tracked for tests that care about the refresh side effect.
 * Discovery flows are derived on every emission and take the first [limit] items
 * after the appropriate ordering — deterministic for tests and close enough to
 * production for seam verification.
 */
class FakeBookRepository(
    initialBooks: List<BookListItem> = [],
    initialChapters: Map<String, List<Chapter>> = emptyMap(),
) : BookRepository {
    private val books = MutableStateFlow(initialBooks)
    private val deleted = MutableStateFlow(emptySet<BookId>())
    private val liveBooks = combine(books, deleted) { list, gone -> list.filterNot { it.id in gone } }
    private val chaptersByBookId = initialChapters.toMutableMap()
    private var _refreshCount = 0

    /** Number of times [refreshBooks] was called. */
    val refreshCount: Int get() = _refreshCount

    override suspend fun refreshBooks(): AppResult<Unit> {
        _refreshCount++
        return AppResult.Success(Unit)
    }

    override suspend fun getChapters(bookId: String): List<Chapter> = chaptersByBookId[bookId].orEmpty()

    private val heldChapters = mutableMapOf<String, CompletableDeferred<Unit>>()

    /** Test helper: [observeChapters] for [bookId] emits nothing until [releaseChapters] (a query still running). */
    fun holdChapters(bookId: String) {
        heldChapters[bookId] = CompletableDeferred()
    }

    /** Test helper: let the held [observeChapters] for [bookId] answer. */
    fun releaseChapters(bookId: String) {
        heldChapters.remove(bookId)?.complete(Unit)
    }

    override fun observeChapters(bookId: String): Flow<List<Chapter>> =
        flow {
            heldChapters[bookId]?.await()
            emit(chaptersByBookId[bookId].orEmpty())
            awaitCancellation() // Room's observers stay open, as the StateFlow this replaced did.
        }

    override fun observeBookTierLabels(bookId: String): Flow<TierLabels> = MutableStateFlow(TierLabels.None)

    /** Each book's revision and stored match, as Room would hold them; set with [setMatchRecord]. */
    private val matchRecords = MutableStateFlow<Map<String, BookMatchRecord>>(emptyMap())

    /** Seeds (or with null, removes) [bookId]'s revision and last match. */
    fun setMatchRecord(
        bookId: String,
        record: BookMatchRecord?,
    ) {
        matchRecords.value =
            if (record == null) matchRecords.value - bookId else matchRecords.value + (bookId to record)
    }

    override fun observeMatchRecord(bookId: String): Flow<BookMatchRecord?> = matchRecords.map { it[bookId] }

    /** A book is "live" in this fake when it is present in the current [books] list and not [markDeleted]. */
    override fun observeIsBookLive(id: String): Flow<Boolean> =
        liveBooks.map { list -> list.any { it.id == BookId(id) } }

    /** Test helper: [id] is deleted, or out of the listener's reach. Its row stays, as it does in Room. */
    fun markDeleted(id: String) {
        deleted.value += BookId(id)
    }

    override fun observeRandomUnstartedBooks(limit: Int): Flow<List<DiscoveryPick>> =
        books.asStateFlow().map { list -> list.take(limit).map(::toDiscoveryPick) }

    override fun observeRecentlyAddedBooks(limit: Int): Flow<List<DiscoveryBook>> =
        books.asStateFlow().map { list ->
            list.sortedByDescending { it.addedAt.epochMillis }.take(limit).map(::toDiscoveryBook)
        }

    override fun observeBookListItems(): Flow<List<BookListItem>> = liveBooks

    override fun observeBookListItems(ids: List<String>): Flow<List<BookListItem>> {
        val wanted = ids.map(::BookId).toSet()
        return liveBooks.map { list -> list.filter { it.id in wanted } }
    }

    override fun observeBookListItemsWithDeleted(ids: List<String>): Flow<List<BookListItem>> {
        val wanted = ids.map(::BookId).toSet()
        return books.asStateFlow().map { list -> list.filter { it.id in wanted } }
    }

    override suspend fun getBookListItem(id: String): BookListItem? = books.value.firstOrNull { it.id == BookId(id) }

    override suspend fun getBookListItems(ids: List<String>): List<BookListItem> {
        val wanted = ids.map(::BookId).toSet()
        return books.value.filter { it.id in wanted }
    }

    private val details = MutableStateFlow<Map<String, BookDetail>>(emptyMap())

    /** How many times [observeBookDetail] was subscribed to — the full read an always-on probe must not make. */
    var observeBookDetailCalls = 0
        private set

    override fun observeBookDetail(id: String): Flow<BookDetail?> {
        observeBookDetailCalls++
        return details.asStateFlow().map { it[id] }
    }

    override fun observeBookExists(id: String): Flow<Boolean> = details.asStateFlow().map { id in it }

    override fun observeBookDurationMs(id: String): Flow<Long?> = details.asStateFlow().map { it[id]?.duration }

    override fun observeFirstSeriesId(id: String): Flow<String?> =
        details.asStateFlow().map { it[id]?.series?.firstOrNull()?.seriesId }

    override fun search(query: String): Flow<List<BookListItem>> = MutableStateFlow([])

    override suspend fun getBookDetail(id: String): BookDetail? = details.value[id]

    /** Test helper: set (or replace) the detail [observeBookDetail] emits for its book. */
    fun setBookDetail(detail: BookDetail) {
        details.value = details.value + (detail.id.value to detail)
    }

    /** Test helper: remove [id]'s detail, as if its Room row were deleted. */
    fun removeBookDetail(id: String) {
        details.value = details.value - id
    }

    /** Not exercised here — these fakes cover read paths, and a delete is a server-only write. */
    override suspend fun deleteBook(id: BookId): AppResult<Unit> = AppResult.Success(Unit)

    /** Test helper: the current book list (what [setBooks] last set). */
    fun currentBooks(): List<BookListItem> = books.value

    /** Test helper: replace the book list, emitting to all observers. */
    fun setBooks(list: List<BookListItem>) {
        books.value = list
    }

    /** Test helper: set chapters for [bookId]. */
    fun setChapters(
        bookId: String,
        chapters: List<Chapter>,
    ) {
        chaptersByBookId[bookId] = chapters
    }

    private fun toDiscoveryPick(book: BookListItem): DiscoveryPick =
        DiscoveryPick(
            id = book.id.value,
            title = book.title,
            authorName = book.authors.firstOrNull()?.name,
            coverPath = book.coverPath,
            coverHash = book.coverHash,
            seriesName = book.seriesName,
            sequenceLabel = book.seriesSequenceLabel,
            durationMs = book.duration,
        )

    private fun toDiscoveryBook(book: BookListItem): DiscoveryBook =
        DiscoveryBook(
            id = book.id.value,
            title = book.title,
            authorName = book.authors.firstOrNull()?.name,
            coverPath = book.coverPath,
            createdAt = book.addedAt.epochMillis,
        )
}
