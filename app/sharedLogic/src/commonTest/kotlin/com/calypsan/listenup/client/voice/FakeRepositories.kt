package com.calypsan.listenup.client.voice

import com.calypsan.listenup.client.domain.model.BookMatchRecord
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.SearchFacets
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.model.SeriesLineage
import com.calypsan.listenup.client.domain.model.SeriesSearchResponse
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.model.TierLabels
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DiscoveryBook
import com.calypsan.listenup.client.domain.repository.DiscoveryPick
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

// ========== Fake Search Repository ==========

/**
 * Fake implementation of SearchRepository for testing.
 *
 * Configurable search results and error simulation for testing
 * different resolution scenarios including error paths.
 */
class FakeSearchRepository : SearchRepository {
    var searchResults: List<SearchHit> = []
    var lastQuery: String? = null
    var lastTypes: List<SearchHitType>? = null

    /** Set to non-null to make search throw this exception */
    var exceptionToThrow: Exception? = null

    /**
     * Convenience method to set search results from vararg.
     */
    fun setResults(vararg hits: SearchHit) {
        searchResults = hits.toList()
        exceptionToThrow = null
    }

    /**
     * Configure the repository to throw an exception on next search.
     */
    fun setError(exception: Exception) {
        exceptionToThrow = exception
    }

    override suspend fun search(
        query: String,
        types: List<SearchHitType>?,
        genres: List<String>?,
        genrePath: String?,
        limit: Int,
    ): AppResult<SearchResult> {
        exceptionToThrow?.let { throw it }

        lastQuery = query
        lastTypes = types
        return AppResult.Success(
            SearchResult(
                query = query,
                total = searchResults.size,
                tookMs = 10,
                hits = searchResults.take(limit),
                facets = SearchFacets(),
            ),
        )
    }

    /** Models the SQL exclusion: held hits never come back, and [limit] applies after it. */
    override suspend fun searchPlayableBooks(
        query: String,
        limit: Int,
    ): List<SearchHit> {
        exceptionToThrow?.let { throw it }

        lastQuery = query
        lastTypes = [SearchHitType.BOOK]
        return searchResults.filter { it.type == SearchHitType.BOOK && !it.isHeld }.take(limit)
    }
}

// ========== Fake Home Repository ==========

/**
 * Fake implementation of HomeRepository for testing.
 *
 * Provides configurable continue listening data for testing resume scenarios.
 */
class FakeHomeRepository : HomeRepository {
    var continueListeningBooks: List<ContinueListeningBook> = []

    /**
     * Set the continue listening book (most recently played).
     */
    fun setContinueListening(vararg books: ContinueListeningBook) {
        continueListeningBooks = books.toList()
    }

    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> =
        AppResult.Success(continueListeningBooks.take(limit))

    override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> = emptyFlow()

    override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> =
        MutableStateFlow(
            continueListeningBooks.take(limit).map { book ->
                ContinueListeningItem.Ready(bookId = book.bookId, book = book)
            },
        )
}

// ========== Fake Book Repository ==========

/**
 * Fake implementation of BookRepository for testing.
 *
 * Stores books in memory for testing book lookup scenarios.
 */
class FakeBookRepository : BookRepository {
    private val books = mutableMapOf<String, BookListItem>()
    private val chapters = mutableMapOf<String, List<Chapter>>()

    fun addBook(book: BookListItem) {
        books[book.id.value] = book
    }

    fun addChapters(
        bookId: String,
        bookChapters: List<Chapter>,
    ) {
        chapters[bookId] = bookChapters
    }

    override suspend fun refreshBooks(): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun getChapters(bookId: String): List<Chapter> = chapters[bookId].orEmpty()

    override fun observeChapters(bookId: String): Flow<List<Chapter>> = MutableStateFlow(chapters[bookId].orEmpty())

    override fun observeBookTierLabels(bookId: String): Flow<TierLabels> = MutableStateFlow(TierLabels.None)

    override fun observeMatchRecord(bookId: String): Flow<BookMatchRecord?> = MutableStateFlow(null)

    override fun observeIsBookLive(id: String): Flow<Boolean> = MutableStateFlow(true)

    override fun observeRandomUnstartedBooks(limit: Int): Flow<List<DiscoveryPick>> = MutableStateFlow([])

    override fun observeRecentlyAddedBooks(limit: Int): Flow<List<DiscoveryBook>> = MutableStateFlow([])

    override fun observeBookListItems(): Flow<List<BookListItem>> = MutableStateFlow(books.values.toList())

    override fun observeBookListItems(ids: List<String>): Flow<List<BookListItem>> =
        MutableStateFlow(ids.mapNotNull { books[it] })

    override fun observeBookListItemsWithDeleted(ids: List<String>): Flow<List<BookListItem>> =
        observeBookListItems(ids)

    override suspend fun getBookListItem(id: String): BookListItem? = books[id]

    override suspend fun getBookListItems(ids: List<String>): List<BookListItem> = ids.mapNotNull { books[it] }

    override fun observeBookDetail(id: String): Flow<BookDetail?> = MutableStateFlow(null)

    override fun observeBookExists(id: String): Flow<Boolean> = MutableStateFlow(false)

    override fun observeBookDurationMs(id: String): Flow<Long?> = MutableStateFlow(null)

    override fun observeFirstSeriesId(id: String): Flow<String?> = MutableStateFlow(null)

    override fun search(query: String): Flow<List<BookListItem>> = MutableStateFlow([])

    override suspend fun getBookDetail(id: String): BookDetail? = null

    /** Not exercised here — these fakes cover read paths, and a delete is a server-only write. */
    override suspend fun deleteBook(id: BookId): AppResult<Unit> = AppResult.Success(Unit)
}

// ========== Fake Inbox Repository ==========

// ========== Fake Series Repository ==========

/**
 * Fake implementation of SeriesRepository for testing.
 *
 * Stores series data in memory for testing series navigation scenarios.
 */
class FakeSeriesRepository : SeriesRepository {
    private val seriesMap = mutableMapOf<String, Series>()
    private val seriesBooks = mutableMapOf<String, List<String>>()
    private val seriesWithBooksMap = mutableMapOf<String, SeriesWithBooks>()
    private val bookSeriesMap = mutableMapOf<String, String>()

    fun addSeries(series: Series) {
        seriesMap[series.id.value] = series
    }

    /**
     * Add a series with its book IDs in one call.
     */
    fun addSeries(
        series: Series,
        bookIds: List<String>,
    ) {
        seriesMap[series.id.value] = series
        seriesBooks[series.id.value] = bookIds
    }

    fun setBookIdsForSeries(
        seriesId: String,
        bookIds: List<String>,
    ) {
        seriesBooks[seriesId] = bookIds
    }

    fun setSeriesWithBooks(seriesWithBooks: SeriesWithBooks) {
        seriesWithBooksMap[seriesWithBooks.series.id.value] = seriesWithBooks
    }

    fun setSeriesForBook(
        bookId: String,
        seriesId: String,
    ) {
        bookSeriesMap[bookId] = seriesId
    }

    override fun observeAll(): Flow<List<Series>> = MutableStateFlow(seriesMap.values.toList())

    override fun observeById(id: String): Flow<Series?> = MutableStateFlow(seriesMap[id])

    override suspend fun getById(id: String): Series? = seriesMap[id]

    override fun observeByBookId(bookId: String): Flow<Series?> {
        val seriesId = bookSeriesMap[bookId]
        return MutableStateFlow(seriesId?.let { seriesMap[it] })
    }

    override suspend fun getBookIdsForSeries(seriesId: String): List<String> = seriesBooks[seriesId].orEmpty()

    override fun observeBookIdsForSeries(seriesId: String): Flow<List<String>> =
        MutableStateFlow(seriesBooks[seriesId].orEmpty())

    override fun observeRootSeriesWithBooks(): Flow<List<SeriesWithBooks>> =
        MutableStateFlow(seriesWithBooksMap.values.toList())

    override fun observeHierarchy(): Flow<SeriesHierarchy> =
        MutableStateFlow(SeriesHierarchy(seriesMap.values.toList(), []))

    override fun observeSeriesWithBooks(seriesId: String): Flow<SeriesWithBooks?> =
        MutableStateFlow(seriesWithBooksMap[seriesId])

    override fun observeSeriesLineage(seriesId: String): Flow<SeriesLineage> = MutableStateFlow(SeriesLineage.Flat)

    override suspend fun searchSeries(
        query: String,
        limit: Int,
    ): SeriesSearchResponse =
        SeriesSearchResponse(
            series = [],
            isOfflineResult = false,
            tookMs = 5,
        )
}

// ========== Test Data Builders ==========

/**
 * Create a test book with sensible defaults.
 */
fun testBook(
    id: String = "book-1",
    title: String = "Test Book",
    authorName: String = "Test Author",
    narratorName: String = "Test Narrator",
    seriesId: String? = null,
    seriesName: String? = null,
    seriesSequence: Double? = null,
    series: List<com.calypsan.listenup.client.domain.model.BookSeries> = [],
    duration: Long = 3_600_000, // 1 hour
): BookListItem {
    // Use explicit series list if provided, otherwise build from individual params
    val bookSeries =
        series.ifEmpty {
            if (seriesId != null && seriesName != null) {
                [
                    com.calypsan.listenup.client.domain.model.BookSeries(
                        seriesId = seriesId,
                        seriesName = seriesName,
                        sequence = seriesSequence,
                    ),
                ]
            } else {
                []
            }
        }

    return BookListItem(
        id = BookId(id),
        libraryId = LibraryId("test-library"),
        folderId = FolderId("test-folder"),
        title = title,
        authors = [BookContributor(id = "author-1", name = authorName, roles = ["author"])],
        narrators = [BookContributor(id = "narrator-1", name = narratorName, roles = ["narrator"])],
        duration = duration,
        coverPath = null,
        addedAt = Timestamp(1000),
        updatedAt = Timestamp(1000),
        series = bookSeries,
    )
}

/**
 * Create a test BookSeries with sensible defaults.
 */
fun testBookSeries(
    seriesId: String,
    seriesName: String,
    sequence: Double? = null,
) = com.calypsan.listenup.client.domain.model.BookSeries(
    seriesId = seriesId,
    seriesName = seriesName,
    sequence = sequence,
)

/**
 * Create a test series with sensible defaults.
 */
fun testSeries(
    id: String = "series-1",
    name: String = "Test Series",
): Series =
    Series(
        id = SeriesId(id),
        name = name,
        createdAt = Timestamp(1000),
    )

/**
 * Create a test continue listening book with sensible defaults.
 */
fun testContinueListeningBook(
    bookId: String = "book-1",
    title: String = "Test Book",
    authorNames: String = "Test Author",
    currentPositionMs: Long = 1_800_000, // 30 minutes
    totalDurationMs: Long = 3_600_000, // 1 hour
    lastPlayedAtMs: Long = 1_705_314_600_000L,
): ContinueListeningBook =
    ContinueListeningBook(
        bookId = bookId,
        title = title,
        authorNames = authorNames,
        narratorNames = null,
        coverPath = null,
        currentPositionMs = currentPositionMs,
        totalDurationMs = totalDurationMs,
        lastPlayedAtMs = lastPlayedAtMs,
        isDownloaded = false,
    )

/**
 * Create a test search hit with sensible defaults.
 */
fun testSearchHit(
    id: String = "book-1",
    type: SearchHitType = SearchHitType.BOOK,
    name: String = "Test Book",
    author: String? = "Test Author",
    score: Float = 1.0f,
): SearchHit =
    SearchHit(
        id = id,
        type = type,
        name = name,
        author = author,
        score = score,
    )
