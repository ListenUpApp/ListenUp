package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.domain.BookProgress
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesResumeUi
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** Renders [SeriesDetailPage] with no-op callback defaults for specs. */
@Composable
@Suppress("LongParameterList")
internal fun testSeriesDetailPage(
    state: SeriesDetailUiState,
    onOpenLibrary: () -> Unit = {},
    onOpenBook: (String) -> Unit = {},
    onPlayBook: (String) -> Unit = {},
    onPlayPart: (String) -> Unit = {},
    onOpenPart: (OrderedBookRow) -> Unit = {},
    onEdit: () -> Unit = {},
    onOpenSeries: (String) -> Unit = {},
    onToggleSection: (String) -> Unit = {},
    onChooseOrder: (SeriesOrderChoiceUi) -> Unit = {},
    onToggleNotInOrder: () -> Unit = {},
    onOpenNewOrder: () -> Unit = {},
    onCreateOrder: (String) -> Unit = {},
    onClearNewOrderError: () -> Unit = {},
    onDismissNewOrder: () -> Unit = {},
    onEditOrder: (String, String) -> Unit = { _, _ -> },
    addSubSeries: AddSubSeriesUiState = AddSubSeriesUiState.Closed(),
    onAddSubSeriesEvent: (AddSubSeriesEvent) -> Unit = {},
    onOpenContributor: (String) -> Unit = {},
) {
    SeriesDetailPage(
        state = state,
        onOpenLibrary = onOpenLibrary,
        onOpenBook = onOpenBook,
        onPlayBook = onPlayBook,
        onPlayPart = onPlayPart,
        onOpenPart = onOpenPart,
        onEdit = onEdit,
        onOpenSeries = onOpenSeries,
        onToggleSection = onToggleSection,
        onChooseOrder = onChooseOrder,
        onToggleNotInOrder = onToggleNotInOrder,
        onOpenNewOrder = onOpenNewOrder,
        onCreateOrder = onCreateOrder,
        onClearNewOrderError = onClearNewOrderError,
        onDismissNewOrder = onDismissNewOrder,
        onEditOrder = onEditOrder,
        addSubSeries = addSubSeries,
        onAddSubSeriesEvent = onAddSubSeriesEvent,
        onOpenContributor = onOpenContributor,
    )
}

/**
 * A loaded series, for specs about the hero, the reading order and the resume target.
 *
 * Lives here rather than in the page it drives — the same split
 * [readyContributor][com.calypsan.listenup.web.features.contributordetail.readyContributor] makes —
 * so the page renders whatever the shared ViewModel gives it.
 *
 * [totalDuration] defaults to a value the [books] do NOT sum to. The real ViewModel derives the
 * stat from every book's duration, and a fixture where the two happen to agree would hide a
 * regression in which the hero quietly summed the rows it was rendering instead of reading the
 * stat it was handed.
 */
internal fun readySeries(
    seriesId: String = "s-stormlight",
    seriesName: String = "The Stormlight Archive",
    seriesDescription: String? = null,
    seriesAuthors: List<BookContributor> = [BookContributor(id = "c1", name = "Brandon Sanderson")],
    books: List<BookListItem> =
        [seriesBook("b1", "The Way of Kings", 1.0), seriesBook("b2", "Words of Radiance", 2.0)],
    bookProgress: Map<BookId, BookProgress.InProgress> = emptyMap(),
    finishedBookIds: Set<BookId> = [],
    resumeTarget: BookId? = books.firstOrNull()?.id,
    totalDuration: Duration = DEFAULT_TOTAL_DURATION,
    canEditMetadata: Boolean = false,
): SeriesDetailUiState.Ready =
    SeriesDetailUiState.Ready(
        seriesId = seriesId,
        seriesName = seriesName,
        seriesDescription = seriesDescription,
        seriesAuthors = seriesAuthors,
        seriesNarrator = "Michael Kramer",
        coverPath = null,
        featuredBookId = books.firstOrNull()?.id?.value,
        totalDuration = totalDuration,
        books = books,
        bookProgress = bookProgress,
        finishedBookIds = finishedBookIds,
        resumeTarget = resumeTarget,
        canEditMetadata = canEditMetadata,
        // As the ViewModel builds it: the series is under way once any book is begun or finished.
        resumeBook =
            books.firstOrNull { it.id == resumeTarget }?.let { book ->
                SeriesResumeUi(
                    bookId = book.id.value,
                    title = book.title,
                    seriesName = seriesName,
                    sequence = book.seriesSequenceLabel,
                    hasStarted = bookProgress.isNotEmpty() || finishedBookIds.isNotEmpty(),
                )
            },
    )

/**
 * A book in [seriesId] at [sequence].
 *
 * The membership is on the book, not alongside it, because that is where the page reads a position
 * from — a fixture that carried the sequence separately would let a page that renders the wrong
 * series' number still pass.
 */
internal fun seriesBook(
    id: String,
    title: String,
    sequence: Double?,
    seriesId: String = "s-stormlight",
    authors: List<BookContributor> = [BookContributor(id = "c1", name = "Brandon Sanderson")],
    extraSeries: List<BookSeries> = [],
): BookListItem =
    BookListItem(
        id = BookId(id),
        libraryId = LibraryId("library-1"),
        folderId = FolderId("folder-1"),
        title = title,
        authors = authors,
        narrators = [],
        duration = DEFAULT_BOOK_DURATION_MS,
        coverPath = null,
        addedAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
        // [extraSeries] comes FIRST on purpose. A book in two series has two positions, and a
        // page that read `series.first()` would be right by luck if this series led the list —
        // so it does not. Nothing guarantees an order here in production either.
        series =
            extraSeries + BookSeries(seriesId = seriesId, seriesName = "The Stormlight Archive", sequence = sequence),
    )

private val DEFAULT_TOTAL_DURATION = 92.hours

private const val DEFAULT_BOOK_DURATION_MS = 45L * 3600 * 1000
