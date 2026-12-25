
package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrDefault
import com.calypsan.listenup.client.core.Failure
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.client.data.local.db.BookSearchResult
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.SearchDao
import com.calypsan.listenup.client.data.local.db.SeriesDao
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.local.db.TagEntity
import com.calypsan.listenup.client.data.local.db.coverPathFor
import com.calypsan.listenup.client.data.repository.common.QueryUtils
import com.calypsan.listenup.client.domain.model.SearchFacets
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.model.SearchResult
import com.calypsan.listenup.client.domain.repository.AddableBookMatch
import com.calypsan.listenup.client.domain.repository.AddableBookSearch
import com.calypsan.listenup.client.domain.repository.ImageStorage
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlin.time.measureTimedValue

private val logger = KotlinLogging.logger {}

/**
 * Repository for search operations, backed entirely by the local Room FTS5 index.
 *
 * The server has no search index of its own — server-side FTS5 was dropped along with its
 * indexes — so for a client that already holds the library in Room there is nothing to gain
 * from a network round-trip anyway: search reads the local index directly. This is faster,
 * works offline by construction, and is correctly scoped to the books this client can see.
 *
 * The local index is kept in sync by [com.calypsan.listenup.client.data.sync.FtsPopulator], which
 * rebuilds it after each catch-up/scan and self-heals an empty index on startup.
 *
 * @property searchDao Local FTS5 search DAO
 * @property seriesDao For where each series hit sits in the hierarchy, and its book count
 * @property chapterDao For the names of the stories in a book, which the index doesn't have
 * @property imageStorage For resolving local cover paths
 */
internal class SearchRepositoryImpl(
    private val searchDao: SearchDao,
    private val seriesDao: SeriesDao,
    private val chapterDao: ChapterDao,
    private val imageStorage: ImageStorage,
) : com.calypsan.listenup.client.domain.repository.SearchRepository,
    AddableBookSearch {
    /**
     * Search across books, contributors, series, and tags against the local FTS5 index.
     *
     * @param query Search query string
     * @param types Types to search (null = all)
     * @param genres Unused locally (server-only genre faceting); accepted for interface parity
     * @param genrePath Unused locally; accepted for interface parity
     * @param limit Max results per type
     * @return the hits of every type that could be read; a failure when none of the requested types could be
     */
    override suspend fun search(
        query: String,
        types: List<SearchHitType>?,
        genres: List<String>?,
        genrePath: String?,
        limit: Int,
    ): AppResult<SearchResult> {
        val sanitizedQuery = QueryUtils.sanitize(query)
        if (sanitizedQuery.isBlank()) {
            return AppResult.Success(
                SearchResult(
                    query = query,
                    total = 0,
                    tookMs = 0,
                    hits = [],
                ),
            )
        }
        return searchLocal(sanitizedQuery, types, limit)
    }

    /**
     * Book-only local FTS5 search that leaves out held books in SQL, before [limit]
     * ([SearchDao.searchUnheldBooks]). A failing index read yields an empty list.
     */
    override suspend fun searchPlayableBooks(
        query: String,
        limit: Int,
    ): List<SearchHit> {
        val sanitizedQuery = QueryUtils.sanitize(query)
        if (sanitizedQuery.isBlank()) return []
        return withContext(IODispatcher) {
            safeSearch("Playable book FTS") {
                searchDao
                    .searchUnheldBooks(QueryUtils.toFtsQuery(sanitizedQuery), limit)
                    .map { it.toSearchHit(imageStorage) }
            }.getOrDefault { [] }
        }
    }

    override suspend fun searchBooksToAdd(
        query: String,
        limit: Int,
    ): List<AddableBookMatch> {
        val sanitizedQuery = QueryUtils.sanitize(query)
        if (sanitizedQuery.isBlank()) return []
        return withContext(IODispatcher) {
            val byBook =
                safeSearch("Addable book FTS") {
                    searchDao.searchUnheldBooks(QueryUtils.toFtsQuery(sanitizedQuery), limit).map { it.book.id }
                }.getOrDefault { [] }
            val byChapter =
                if (sanitizedQuery.length < AddableBookSearch.MIN_CHAPTER_QUERY_LENGTH) {
                    []
                } else {
                    safeSearch("Chapter title") {
                        chapterDao.searchUnheldByTitle(QueryUtils.toContainsPattern(sanitizedQuery), limit)
                    }.getOrDefault { [] }
                }
            val chapterTitles = byChapter.associate { it.bookId to it.title }
            (byBook + chapterTitles.keys).distinct().map { AddableBookMatch(it, chapterTitles[it]) }
        }
    }

    /**
     * Local Room FTS5 search.
     */
    private suspend fun searchLocal(
        query: String,
        types: List<SearchHitType>?,
        limit: Int,
    ): AppResult<SearchResult> =
        withContext(IODispatcher) {
            val [perType, duration] =
                measureTimedValue {
                    val ftsQuery = QueryUtils.toFtsQuery(query)
                    SearchHitType.entries
                        .filter { types == null || it in types }
                        .map { type -> searchType(type = type, query = query, ftsQuery = ftsQuery, limit = limit) }
                }
            val failures = perType.filterIsInstance<AppResult.Failure>()
            if (failures.isNotEmpty() && failures.size == perType.size) return@withContext failures.first()

            val hits = perType.flatMap { it.getOrDefault { [] } }
            AppResult.Success(
                SearchResult(
                    query = query,
                    total = hits.size,
                    tookMs = duration.inWholeMilliseconds,
                    hits = hits,
                    facets = SearchFacets(), // No facets in local search
                ),
            )
        }

    private suspend fun searchType(
        type: SearchHitType,
        query: String,
        ftsQuery: String,
        limit: Int,
    ): AppResult<List<SearchHit>> =
        when (type) {
            SearchHitType.BOOK -> {
                safeSearch("Book FTS") {
                    searchDao.searchBooks(ftsQuery, limit).map { it.toSearchHit(imageStorage) }
                }
            }

            SearchHitType.CONTRIBUTOR -> {
                safeSearch("Contributor FTS") {
                    searchDao.searchContributors(ftsQuery, limit / 2).map { it.toSearchHit() }
                }
            }

            SearchHitType.SERIES -> {
                safeSearch("Series FTS") {
                    val matches = searchDao.searchSeries(ftsQuery, limit / 2)
                    val hierarchy =
                        if (matches.isEmpty()) {
                            SeriesHierarchy.Empty
                        } else {
                            hierarchyOf(seriesDao.getAll(), seriesDao.getVisibleMemberships())
                        }
                    matches.map { it.toSearchHit(hierarchy) }
                }
            }

            SearchHitType.TAG -> {
                // Tags use simple LIKE query, not FTS - use original query without *
                safeSearch("Tag") {
                    searchDao.searchTags(query, limit / 2).map { it.toSearchHit() }
                }
            }
        }

    /**
     * Run one per-type local FTS fetch, isolating its failure so a single failing
     * type can't sink the whole [searchLocal] result. Re-throws
     * [CancellationException] to preserve structured concurrency.
     */
    private inline fun <T> safeSearch(
        label: String,
        fetch: () -> List<T>,
    ): AppResult<List<T>> =
        try {
            AppResult.Success(fetch())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "$label search failed" }
            Failure(e)
        }
}

// --- Extension functions for mapping ---

private fun BookSearchResult.toSearchHit(imageStorage: ImageStorage): SearchHit {
    val coverPath = imageStorage.coverPathFor(book.id, book.coverDownloadedAt)

    return SearchHit(
        id = book.id.value,
        type = SearchHitType.BOOK,
        name = book.title,
        subtitle = book.subtitle,
        author = authorName, // Author from FTS denormalized data
        narrator = null,
        seriesName = null, // Series now in junction table - acceptable for offline
        duration = book.totalDuration,
        bookCount = null,
        coverPath = coverPath,
        coverHash = book.coverHash,
        score = 1.0f, // No scoring in local search
        isHeld = isHeld,
    )
}

private fun ContributorEntity.toSearchHit(): SearchHit =
    SearchHit(
        id = id.value,
        type = SearchHitType.CONTRIBUTOR,
        name = name,
        bookCount = null, // Would need count - acceptable for offline
        score = 1.0f,
        imagePath = imagePath,
        imageFrame = imageFrame?.frame,
    )

private fun SeriesEntity.toSearchHit(hierarchy: SeriesHierarchy): SearchHit =
    SearchHit(
        id = id.value,
        type = SearchHitType.SERIES,
        name = name,
        bookCount = hierarchy.bookCount(id.value),
        score = 1.0f,
        seriesPath = hierarchy.pathNames(id.value),
    )

private fun TagEntity.toSearchHit(): SearchHit =
    SearchHit(
        id = id,
        type = SearchHitType.TAG,
        name = name,
        bookCount = null,
        score = 1.0f,
    )
