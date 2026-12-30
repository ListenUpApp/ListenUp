package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.data.local.db.BookNamesRow
import com.calypsan.listenup.client.data.local.db.BookSearchResult
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.SearchDao
import com.calypsan.listenup.client.data.local.db.SeriesEntity
import com.calypsan.listenup.client.data.repository.common.QueryUtils

/** SQLite takes at least this many values in one statement. */
private const val IDS_PER_READ = 500

/**
 * The one search over the library on this device, for every page, picker, assistant and car that looks for something.
 *
 * It compares the names of everything there is with what was typed ([SearchWords]), so that a good answer is never cut
 * off by a limit, however many descriptions happen to have the words in them. Only what is left of the limit is filled
 * from the text index: first where a word begins with what was typed, then where the letters are anywhere.
 */
internal class LibrarySearch(
    private val searchDao: SearchDao,
) {
    /** The [limit] best books for [text], best first, those held for review among them and marked. */
    suspend fun books(
        text: String,
        limit: Int,
    ): List<BookSearchResult> =
        books(text = text, limit = limit, rows = searchDao.bookNames(), fill = searchDao::searchBooks)

    /** [books] without those held for review, which take nobody's place. */
    suspend fun unheldBooks(
        text: String,
        limit: Int,
    ): List<BookSearchResult> =
        books(
            text = text,
            limit = limit,
            rows = searchDao.bookNames().filterNot { it.isHeld },
            fill = searchDao::searchUnheldBooks,
        )

    /** The [limit] best people for [text], best first. */
    suspend fun contributors(
        text: String,
        limit: Int,
    ): List<ContributorEntity> {
        val names =
            searchDao.contributorNames().map {
                Named(it.contributorId, SearchNames(title = it.name, others = [it.sortName, it.aliases]))
            }
        return best(
            text = text,
            limit = limit,
            all = names,
            idOf = { it.id.value },
            read = searchDao::getLiveContributorsByIds,
            fill = searchDao::searchContributors,
        )
    }

    /** The [limit] best series for [text], best first. */
    suspend fun series(
        text: String,
        limit: Int,
    ): List<SeriesEntity> =
        best(
            text = text,
            limit = limit,
            all = searchDao.seriesNames().map { Named(it.id, SearchNames(title = it.name)) },
            idOf = { it.id.value },
            read = searchDao::getLiveSeriesByIds,
            fill = searchDao::searchSeries,
        )

    private suspend fun books(
        text: String,
        limit: Int,
        rows: List<BookNamesRow>,
        fill: suspend (query: String, limit: Int) -> List<BookSearchResult>,
    ): List<BookSearchResult> {
        val rowsById = rows.associateBy { it.bookId }
        return best(
            text = text,
            limit = limit,
            all = rows.map { Named(it.bookId, it.names()) },
            idOf = { it.book.id.value },
            read = { ids ->
                searchDao.getLiveBooksByIds(ids).map { book ->
                    val row = rowsById.getValue(book.id.value)
                    BookSearchResult(book = book, authorName = row.author, isHeld = row.isHeld)
                }
            },
            fill = fill,
        )
    }

    private suspend fun <T : Any> best(
        text: String,
        limit: Int,
        all: List<Named>,
        idOf: (T) -> String,
        read: suspend (ids: List<String>) -> List<T>,
        fill: suspend (query: String, limit: Int) -> List<T>,
    ): List<T> {
        val ids = SearchWords(text).best(all, limit)
        val byId = ids.chunked(IDS_PER_READ).flatMap { read(it) }.associateBy(idOf)
        val found = ids.mapNotNullTo(mutableListOf()) { byId[it] }
        val seen = ids.toHashSet()
        for (query in [QueryUtils.toWordStartQuery(text), QueryUtils.toFtsQuery(text)]) {
            if (query.isNullOrEmpty() || found.size >= limit) continue
            // As many more as may turn out to be here already.
            val more = fill(query, limit + seen.size).filter { seen.add(idOf(it)) }
            found.addAll(more.take(limit - found.size))
        }
        return found
    }
}

private data class Named(
    val id: String,
    val names: SearchNames,
)

/** The ids of the [limit] best of [all], best first, and by title where nothing else tells two apart. */
private fun SearchWords.best(
    all: List<Named>,
    limit: Int,
): List<String> =
    all
        .asSequence()
        .mapNotNull { named -> rank(named.names)?.let { named to it } }
        .sortedWith(compareBy({ it.second }, { it.first.names.title }))
        .take(limit)
        .map { it.first.id }
        .toList()

private fun BookNamesRow.names() =
    SearchNames(title = title, series = seriesName, author = author, narrator = narrator, others = [subtitle, genres])
