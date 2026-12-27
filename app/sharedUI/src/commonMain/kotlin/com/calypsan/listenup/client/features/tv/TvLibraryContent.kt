package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.presentation.library.SortCategory
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.ContributorWithBookCount
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.model.ShelfCover
import com.calypsan.listenup.client.presentation.library.BookStatusFilter
import com.calypsan.listenup.client.presentation.library.LetterSection
import com.calypsan.listenup.client.presentation.library.LibraryUiState
import com.calypsan.listenup.client.presentation.library.SortState

/** The four ways into the library. */
internal enum class TvLibraryTab { Books, Series, Authors, Narrators }

/** What the Library page shows. */
internal sealed interface TvLibraryContent {
    data object Loading : TvLibraryContent

    data object Failed : TvLibraryContent

    /** No books on the server yet. */
    data object Empty : TvLibraryContent

    /** The first books are on their way. */
    data class Arriving(
        val scan: ScanProgressState?,
    ) : TvLibraryContent

    /**
     * @property choice What of the books is shown and how they are sorted; null on the other tabs, which have no choice.
     */
    data class Shown(
        val things: TvThings,
        val letters: TvLetters,
        val choice: TvBookChoice?,
    ) : TvLibraryContent
}

/** Whether the books stand in the order of [category]. */
internal fun TvLibraryContent.isSortedBy(category: SortCategory): Boolean =
    this is TvLibraryContent.Shown && choice != null && choice.sort.category == category

/** Which books, in which order. */
internal data class TvBookChoice(
    val filter: BookStatusFilter,
    val sort: SortState,
)

/** What stands in the grid. [keys] are the names [TvPlaces] knows them by. */
internal sealed interface TvThings {
    val keys: List<String>

    /** How far each has been heard is asked for when it is drawn, for it changes while a book plays. */
    data class Books(
        val books: List<TvCell>,
    ) : TvThings {
        override val keys = books.map { it.book.id }
    }

    /** Series, each with a few of its covers. */
    data class Series(
        val series: List<TvSeriesCell>,
    ) : TvThings {
        override val keys = series.map { it.id }
    }

    /** Authors or narrators. */
    data class People(
        val people: List<TvPersonCell>,
    ) : TvThings {
        override val keys = people.map { it.contributor.id.value }
    }
}

internal data class TvSeriesCell(
    val id: String,
    val name: String,
    val covers: List<ShelfCover>,
    val bookCount: Int,
    val finishedCount: Int,
)

internal data class TvPersonCell(
    val contributor: Contributor,
    val bookCount: Int,
)

/**
 * The letters a sorted list goes through, each with where it begins. A letter that comes back later in the list is
 * gone to where it is first.
 */
internal data class TvLetters(
    private val sections: List<LetterSection>,
) {
    val steps: List<LetterSection> = sections.distinctBy { it.letter }

    /** The step whose letter the item at [index] is filed under. */
    fun stepOf(index: Int): Int {
        val letter = sections.lastOrNull { it.firstIndex <= index }?.letter
        return steps.indexOfFirst { it.letter == letter }.coerceAtLeast(0)
    }

    /** Every letter to show when all are, with the step it leads to, or null when nothing is filed under it. */
    fun alphabet(): List<Pair<String, Int?>> {
        val filed = steps.withIndex().associate { [step, section] -> section.letter to step }
        val others = steps.map { it.letter }.filter { it !in Latin }
        return (others + Latin).map { it to filed[it] }
    }

    companion object {
        val None = TvLetters([])

        /** Fewer things than this are looked through without a letter, which would only be in the way. */
        const val WORTH_A_LETTER = 40

        private val Latin = ('A'..'Z').map { it.toString() }
    }
}

/** A cover stands for a series with up to this many. */
private const val COVERS = 4

internal fun tvLibraryContent(
    state: LibraryUiState,
    tab: TvLibraryTab,
): TvLibraryContent =
    when (state) {
        LibraryUiState.Loading -> {
            TvLibraryContent.Loading
        }

        is LibraryUiState.Error -> {
            TvLibraryContent.Failed
        }

        is LibraryUiState.Loaded -> {
            when {
                !state.isEmpty -> state.shown(tab)
                state.isLibraryArriving -> TvLibraryContent.Arriving(state.scanProgress)
                else -> TvLibraryContent.Empty
            }
        }
    }

private fun LibraryUiState.Loaded.shown(tab: TvLibraryTab): TvLibraryContent.Shown {
    val things =
        when (tab) {
            TvLibraryTab.Books -> {
                TvThings.Books(
                    books.map { book ->
                        val shown = book.onTelevision()
                        TvCell(book = shown, under = shown.authors?.let(TvUnder::Words))
                    },
                )
            }

            TvLibraryTab.Series -> {
                TvThings.Series(series.map { it.cell(seriesProgress[it.series.id]?.finishedCount ?: 0) })
            }

            TvLibraryTab.Authors -> {
                TvThings.People(authors.map { it.cell() })
            }

            TvLibraryTab.Narrators -> {
                TvThings.People(narrators.map { it.cell() })
            }
        }
    val letters =
        when (tab) {
            TvLibraryTab.Books -> bookLetters
            TvLibraryTab.Series -> seriesLetters
            TvLibraryTab.Authors -> authorLetters
            TvLibraryTab.Narrators -> narratorLetters
        }
    val isWorthIt = things.keys.size >= TvLetters.WORTH_A_LETTER && letters.distinctBy { it.letter }.size > 1
    return TvLibraryContent.Shown(
        things = things,
        letters = if (isWorthIt) TvLetters(letters) else TvLetters.None,
        choice = if (tab == TvLibraryTab.Books) TvBookChoice(statusFilter, booksSortState) else null,
    )
}

private fun SeriesWithBooks.cell(finished: Int) =
    TvSeriesCell(
        id = series.id.value,
        name = series.name,
        covers =
            booksSortedBySequence().take(COVERS).map { book ->
                ShelfCover(bookId = book.id.value, coverPath = book.coverPath, coverHash = book.coverHash)
            },
        bookCount = books.size,
        finishedCount = finished,
    )

private fun ContributorWithBookCount.cell() = TvPersonCell(contributor = contributor, bookCount = bookCount)
