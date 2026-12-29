package com.calypsan.listenup.client.features.tv

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.ShelfDetail
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksUiState
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.discover_shelf_count
import listenup.composeapp.generated.resources.discover_shelves_count
import listenup.composeapp.generated.resources.home_browse_library
import listenup.composeapp.generated.resources.home_my_shelves
import listenup.composeapp.generated.resources.library_you_dont_have_any_shelves
import listenup.composeapp.generated.resources.player_title_playback_no_longer_available
import listenup.composeapp.generated.resources.shelf_no_books_title
import listenup.composeapp.generated.resources.tv_couldnt_load
import listenup.composeapp.generated.resources.tv_shelf_empty
import listenup.composeapp.generated.resources.tv_shelves_empty
import org.jetbrains.compose.resources.stringResource

/** The books of a series in the order its page shows them, each once, with its number in that order. */
internal fun SeriesDetailUiState.Ready.cells(): List<TvCell> {
    val placed: List<Pair<BookListItem, TvUnder?>> =
        when (val list = order.list) {
            // Not the sections: those fold a finished sub-series away, and here nothing could unfold it.
            SeriesOrderList.Sections -> {
                books.map { it to it.placeOn(seriesId) }
            }

            is SeriesOrderList.ByPublication -> {
                list.rows.map { it.book to it.book.placeOn(seriesId) }
            }

            is SeriesOrderList.Numbered -> {
                list.rows.map { it.book to TvUnder.Place(it.number.toString()) } + list.notInOrder.map { it to null }
            }
        }
    return placed.distinctBy { [book, _] -> book.id }.map { [book, under] ->
        TvCell(book = book.onTelevision(), under = under, mark = book.mark(bookProgress, finishedBookIds))
    }
}

/** Its number in the series whose page this is, or in the sub-series it is in, which is then named. */
private fun BookListItem.placeOn(pageSeriesId: String): TvUnder? {
    val own = series.firstOrNull { it.seriesId == pageSeriesId }
    val shown = own ?: series.firstOrNull()
    return shown?.sequenceLabel?.let { TvUnder.Place(it, series = shown.seriesName.takeIf { own == null }) }
}

private fun BookListItem.mark(
    progress: Map<BookId, BookProgress.InProgress>,
    finished: Set<BookId>,
): TvMark? = if (id in finished) TvMark.Finished else progress[id]?.mark()

/** Somebody's books: their series first, then the rest. */
internal fun ContributorBooksUiState.Ready.cells(): List<TvCell> {
    val inSeries =
        seriesGroups.flatMap { group ->
            group.books.map { book ->
                val number = book.seriesSequenceLabel
                book to if (number == null) TvUnder.Words(group.seriesName) else TvUnder.Place(number, group.seriesName)
            }
        }
    val alone = standaloneBooks.map { it to null }
    return (inSeries + alone).distinctBy { [book, _] -> book.id }.map { [book, under] ->
        TvCell(book = book.onTelevision(), under = under, mark = book.mark(bookProgress, finishedBookIds))
    }
}

/** One series, in order, begun on the next to hear. */
@Composable
internal fun TvSeriesPage(
    state: SeriesDetailUiState,
    frame: TvPageFrame,
    openBook: (bookId: String) -> Unit,
    tryAgain: () -> Unit,
) {
    when (state) {
        SeriesDetailUiState.Idle, SeriesDetailUiState.Loading -> {
            TvLoadingPage(frame)
        }

        is SeriesDetailUiState.Error -> {
            CouldNotLoad(state.message, frame, tryAgain)
        }

        is SeriesDetailUiState.Ready -> {
            val cells = state.cells()
            TvBooksPage(
                header =
                    TvPageHeader(
                        title = state.seriesName,
                        under = countAndFinished(cells.size, state.finishedCount),
                    ),
                cells = cells,
                start = state.resumeTarget?.value,
                frame = frame,
                openBook = openBook,
            )
        }
    }
}

/**
 * What the page of [person] shows of the [books] they wrote or read.
 *
 * @param role What they did, or null for whatever they did most.
 */
internal fun booksOf(
    person: ContributorDetailUiState,
    role: String?,
    books: ContributorBooksUiState,
): ContributorBooksUiState =
    if (role == null && person is ContributorDetailUiState.Ready && person.roleSections.isEmpty()) {
        // Without a role there are no books to ask for, so none would ever arrive.
        ContributorBooksUiState.Ready(
            contributorName = person.contributor.name,
            roleDisplayName = "",
            seriesGroups = [],
            standaloneBooks = [],
            bookProgress = emptyMap(),
            bookCreditedAs = emptyMap(),
        )
    } else {
        books
    }

/**
 * An author or a narrator, and what they wrote or read.
 *
 * @param picture What they look like, once that is known.
 */
@Composable
internal fun TvPersonPage(
    picture: (@Composable () -> Unit)?,
    state: ContributorBooksUiState,
    frame: TvPageFrame,
    openBook: (bookId: String) -> Unit,
    tryAgain: () -> Unit,
) {
    when (state) {
        ContributorBooksUiState.Idle, ContributorBooksUiState.Loading -> {
            TvLoadingPage(frame)
        }

        is ContributorBooksUiState.Error -> {
            CouldNotLoad(state.message, frame, tryAgain)
        }

        is ContributorBooksUiState.Ready -> {
            val cells = state.cells()
            TvBooksPage(
                header =
                    TvPageHeader(
                        title = state.contributorName,
                        under = countAndFinished(cells.size, state.finishedBookIds.size),
                        picture = picture,
                    ),
                cells = cells,
                start = null,
                frame = frame,
                openBook = openBook,
            )
        }
    }
}

/** All of somebody's shelves. */
@Composable
internal fun TvShelvesPage(
    shelves: List<Shelf>,
    frame: TvPageFrame,
    openShelf: (shelfId: String) -> Unit,
    openLibrary: () -> Unit,
) {
    if (shelves.isEmpty()) {
        TvMessagePage(
            message =
                TvMessage(
                    title = stringResource(Res.string.library_you_dont_have_any_shelves),
                    text = stringResource(Res.string.tv_shelves_empty),
                    button = stringResource(Res.string.home_browse_library),
                    onClick = openLibrary,
                ),
            frame = frame,
        )
        return
    }
    val count =
        stringResource(
            if (shelves.size == 1) Res.string.discover_shelf_count else Res.string.discover_shelves_count,
            shelves.size,
        )
    TvGridPage(
        header = TvPageHeader(title = stringResource(Res.string.home_my_shelves), under = count),
        items = shelves,
        keys = shelves.map { it.id.value },
        layout =
            TvGridLayout(
                columns = GRID_COLUMNS,
                cellWidth = ShelfCovers,
                cellHeight = cellHeight(ShelfCovers),
                columnGap = 36.dp,
                rowGap = GridRowGap,
            ),
        frame = frame,
    ) { shelf, modifier ->
        ShelfItem(shelf = shelf, onClick = { openShelf(shelf.id.value) }, modifier = modifier, size = ShelfCovers)
    }
}

private val ShelfCovers = 135.dp

/** The books on one shelf, in the order they were put there. */
@Composable
internal fun TvShelfPage(
    shelf: ShelfDetail,
    frame: TvPageFrame,
    openBook: (bookId: String) -> Unit,
    openLibrary: () -> Unit,
) {
    val header = TvPageHeader(title = shelf.name, under = bookCount(shelf.books.size))
    if (shelf.books.isEmpty()) {
        TvMessagePage(
            message =
                TvMessage(
                    title = stringResource(Res.string.shelf_no_books_title),
                    text = stringResource(Res.string.tv_shelf_empty),
                    button = stringResource(Res.string.home_browse_library),
                    onClick = openLibrary,
                ),
            frame = frame,
            header = header.copy(under = null),
        )
        return
    }
    val cells =
        shelf.books.map { book ->
            val authors = book.authorNames.joinToString().ifBlank { null }
            TvCell(
                book =
                    TvBook(
                        id = book.id.value,
                        title = book.title,
                        authors = authors,
                        coverPath = book.coverPath,
                        coverHash = book.coverHash,
                    ),
                under = authors?.let(TvUnder::Words),
            )
        }
    TvBooksPage(header = header, cells = cells, start = null, frame = frame, openBook = openBook)
}

@Composable
private fun TvBooksPage(
    header: TvPageHeader,
    cells: List<TvCell>,
    start: String?,
    frame: TvPageFrame,
    openBook: (bookId: String) -> Unit,
) {
    // Hidden, taken away or moved elsewhere while they were looking.
    if (cells.isEmpty()) {
        TvMessagePage(
            message = TvMessage(title = stringResource(Res.string.shelf_no_books_title), text = null),
            frame = frame,
            header = header.copy(under = null),
        )
        return
    }
    val layout = bookGrid(cells.size)
    TvGridPage(
        header = header,
        items = cells,
        keys = cells.map { it.book.id },
        layout = layout,
        frame = frame,
        start = start,
    ) { cell, modifier ->
        BookCell(cell = cell, size = layout.cellWidth, onClick = { openBook(cell.book.id) }, modifier = modifier)
    }
}

/** The page's own reason, and trying again. */
@Composable
internal fun CouldNotLoad(
    why: String?,
    frame: TvPageFrame,
    tryAgain: () -> Unit,
) {
    TvMessagePage(
        message =
            TvMessage(
                title = stringResource(Res.string.tv_couldnt_load),
                text = why,
                button = stringResource(Res.string.common_try_again),
                onClick = tryAgain,
            ),
        frame = frame,
    )
}

/** Whatever this page was about isn't here any more. */
@Composable
internal fun TvGonePage(
    why: String?,
    frame: TvPageFrame,
    openLibrary: () -> Unit,
) {
    TvMessagePage(
        message =
            TvMessage(
                title = stringResource(Res.string.player_title_playback_no_longer_available),
                text = why,
                button = stringResource(Res.string.home_browse_library),
                onClick = openLibrary,
            ),
        frame = frame,
    )
}
