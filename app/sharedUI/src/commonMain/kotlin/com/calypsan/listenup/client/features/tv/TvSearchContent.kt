package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.presentation.search.SearchResultCaps
import com.calypsan.listenup.client.presentation.search.SearchUiState

/** What the page says under the words that are searched for. */
internal sealed interface TvSearchContent {
    /** Nothing was asked yet. */
    data object Before : TvSearchContent

    /** Too few letters to search with. */
    data object TooShort : TvSearchContent

    /** The search is on its way, and nothing was found before it. */
    data object Searching : TvSearchContent

    data object Failed : TvSearchContent

    /** Nothing fits [query]. */
    data class Nothing(
        val query: String,
    ) : TvSearchContent

    /** At least one of the three has something in it. */
    data class Found(
        val books: List<TvBook>,
        val series: List<TvFound>,
        val people: List<TvFound>,
    ) : TvSearchContent
}

/** A series or somebody, among what was found. */
internal data class TvFound(
    val id: String,
    val name: String,
    /** Null where it isn't known, or says nothing. */
    val bookCount: Int?,
)

/** A tag has no page on a television, so what is only a tag's name counts as nothing found. */
internal fun SearchUiState.onTelevision(): TvSearchContent =
    when (this) {
        is SearchUiState.Idle -> TvSearchContent.Before
        is SearchUiState.TooShort -> TvSearchContent.TooShort
        is SearchUiState.Searching -> TvSearchContent.Searching
        is SearchUiState.Error -> TvSearchContent.Failed
        is SearchUiState.Results -> found()
    }

private fun SearchUiState.Results.found(): TvSearchContent {
    val hits = result.hits.groupBy { it.type }
    val books = hits[SearchHitType.BOOK].orEmpty().take(SearchResultCaps.BOOK)
    val series = hits[SearchHitType.SERIES].orEmpty().take(SearchResultCaps.SERIES)
    val people = hits[SearchHitType.CONTRIBUTOR].orEmpty().take(SearchResultCaps.CONTRIBUTOR)
    if (books.isEmpty() && series.isEmpty() && people.isEmpty()) return TvSearchContent.Nothing(query)
    return TvSearchContent.Found(
        books = books.map { it.toBook() },
        series = series.map { it.toFound() },
        people = people.map { it.toFound() },
    )
}

private fun SearchHit.toBook() =
    TvBook(id = id, title = name, authors = author?.ifBlank { null }, coverPath = coverPath, coverHash = coverHash)

/** A series that only holds other series counts no books of its own, which would read as an empty one. */
private fun SearchHit.toFound() = TvFound(id = id, name = name, bookCount = bookCount?.takeIf { it > 0 })
