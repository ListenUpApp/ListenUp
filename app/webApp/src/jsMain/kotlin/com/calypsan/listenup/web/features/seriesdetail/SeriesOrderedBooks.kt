package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.domain.BookProgress
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H3
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Ol
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Ul

/** Publication order: one flat list, each book beside the year it came out. */
@Composable
internal fun PublicationBooks(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.ByPublication,
    onOpenBook: (String) -> Unit,
) {
    Ol(attrs = { classes("sd-books", "sd-ol") }) {
        list.rows.forEach { row ->
            key(row.book.id.value) {
                Li {
                    BookRow(
                        book = row.book,
                        lead = row.year?.toString() ?: "No date",
                        leadClass = "sd-year",
                        detail = authorAndLength(row.book),
                        progress = state.bookProgress[row.book.id],
                        isFinished = row.book.id in state.finishedBookIds,
                        onOpen = { onOpenBook(row.book.id.value) },
                    )
                }
            }
        }
    }
}

/**
 * An order someone made: its books, each with its place in the whole of it, then the page's other books in a group of
 * their own that folds.
 */
@Composable
internal fun OrderedBooks(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.Numbered,
    actions: SeriesPageActions,
) {
    if (list.rows.isNotEmpty()) {
        Ol(attrs = { classes("sd-books", "sd-ol") }) {
            list.rows.forEach { row ->
                // By its place in the order, not by book: an order may hold a book twice.
                key(row.entryId) {
                    Li { NumberedBook(state, row) { actions.onOpenBook(row.book.id.value) } }
                }
            }
        }
    }
    if (list.notInOrder.isNotEmpty()) NotInOrder(state, list, actions)
}

/** One place in the order: "4", the book, and "Mistborn Era 1 · Book 3 · 42%". */
@Composable
private fun NumberedBook(
    state: SeriesDetailUiState.Ready,
    row: OrderedBookRow,
    onOpen: () -> Unit,
) {
    val progress = state.bookProgress[row.book.id]
    val isFinished = row.book.id in state.finishedBookIds
    // By number, not by book, for the same reason the rows are keyed by place.
    val isNext = state.resumeBook?.order?.number == row.number
    BookRow(
        book = row.book,
        lead = row.number.toString(),
        leadClass = "sd-num",
        detail = facts(placeLine(row.place), rowStatus(progress, isFinished, isNext)),
        progress = progress,
        isFinished = isFinished,
        onOpen = onOpen,
        isNext = isNext,
    )
}

/**
 * "Not in this order", with how many books that is and, while folded, which ones. The heading is the button that folds
 * it, and stays in place either way, so focus does too.
 */
@Composable
private fun NotInOrder(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.Numbered,
    actions: SeriesPageActions,
) {
    val isFolded = list.isNotInOrderCollapsed
    Div(attrs = { classes("sd-group", "sd-outside") }) {
        Div(attrs = { classes("sd-group-h") }) {
            H3(attrs = { classes("sd-group-t") }) {
                Button(attrs = {
                    classes("sd-group-link")
                    attr("type", "button")
                    attr("aria-expanded", (!isFolded).toString())
                    onClick { actions.onToggleNotInOrder() }
                }) {
                    Text("Not in this order")
                    Icon(if (isFolded) WebIcon.ChevronDown else WebIcon.ChevronUp, size = FOLD_ICON_SIZE)
                }
            }
            Span(attrs = { classes("sd-group-m") }) { Text(outsideSummary(list.notInOrder, isFolded)) }
        }
        if (!isFolded) {
            Ul(attrs = { classes("sd-books", "sd-ol") }) {
                list.notInOrder.forEach { book ->
                    key(book.id.value) {
                        Li { OutsideBook(state, book) { actions.onOpenBook(book.id.value) } }
                    }
                }
            }
        }
    }
}

/** A book outside the order: no number, since it has no place. */
@Composable
private fun OutsideBook(
    state: SeriesDetailUiState.Ready,
    book: BookListItem,
    onOpen: () -> Unit,
) {
    val progress = state.bookProgress[book.id]
    val isFinished = book.id in state.finishedBookIds
    val isNext = book.id == state.resumeTarget && state.resumeBook?.order == null
    BookRow(
        book = book,
        lead = null,
        detail = facts(authorAndLength(book), rowStatus(progress, isFinished, isNext)),
        progress = progress,
        isFinished = isFinished,
        onOpen = onOpen,
        isNext = isNext,
    )
}

/** "42%", "Up next", or null for a book not begun. A finished one is marked at the row's end instead. */
private fun rowStatus(
    progress: BookProgress.InProgress?,
    isFinished: Boolean,
    isNext: Boolean,
): String? =
    when {
        progress != null -> "${progress.percent}%"
        isNext && !isFinished -> "Up next"
        else -> null
    }

/** "2 books", and while folded "2 books · Secret History, The Lost Metal". */
private fun outsideSummary(
    books: List<BookListItem>,
    isFolded: Boolean,
): String = facts(seriesBookCount(books.size), books.joinToString { it.title }.takeIf { isFolded })

private const val FOLD_ICON_SIZE = 16
