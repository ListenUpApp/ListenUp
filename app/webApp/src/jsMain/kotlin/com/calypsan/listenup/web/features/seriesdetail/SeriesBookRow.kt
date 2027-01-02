package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.ProgressBar
import com.calypsan.listenup.web.design.ProgressLook
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * One book in the series: its position, its cover, its title and author, and where the reader is
 * in it.
 *
 * The position comes from THIS series' membership — a book in two series has two positions, and
 * `first()` would show the wrong one on one of the two pages. [BookListItem.series] is searched by
 * [seriesId] rather than indexed by row, because the ViewModel sorts unnumbered books to the end
 * and their row number is not their sequence.
 */
@Composable
internal fun SeriesBookRow(
    book: BookListItem,
    seriesId: String,
    progress: EntryProgressUi?,
    onOpen: () -> Unit,
) {
    BookRow(
        book = book,
        // Absent, not "—": a series with no numbering at all should read as a list of books, not
        // as a column of placeholders.
        lead = sequenceLabel(book, seriesId),
        detail = authorAndLength(book),
        progress = progress,
        onOpen = onOpen,
    )
}

/**
 * A book as every list on a series page draws it, whatever order the list is in.
 *
 * @param lead what the list orders by, in a column before the cover: "#1", a place in an order, a year. Null for none.
 * @param detail the line under the title.
 * @param leadClass how [lead]'s column is drawn.
 * @param title what the row is called: the book, or the part of it the row stands for.
 * @param progress where the reader is with what the row stands for, or null when they haven't started it.
 * @param spoken what a screen reader says instead of the row's text; null for the text itself.
 * @param isNext whether this is the place Continue resumes.
 */
@Composable
internal fun BookRow(
    book: BookListItem,
    lead: String?,
    detail: String,
    progress: EntryProgressUi?,
    onOpen: () -> Unit,
    title: String = book.title,
    spoken: String? = null,
    leadClass: String = "sd-seq",
    isNext: Boolean = false,
) {
    Button(attrs = {
        classes("sd-book")
        if (isNext) {
            classes("is-next")
            attr("aria-current", "true")
        }
        attr("type", "button")
        spoken?.let { attr("aria-label", it) }
        onClick { onOpen() }
    }) {
        lead?.let { Span(attrs = { classes(leadClass) }) { Text(it) } }

        Div(attrs = { classes("sd-book-frame") }) {
            // Decorative: the book's title is the row's own text beside it.
            Cover(
                title = book.title,
                imageUrl = coverUrl(book.id.value, book.coverHash, ROW_COVER_RUNG),
                size = ROW_COVER_SIZE,
                radius = 0,
                decorative = true,
                overlay = { RestrictedMarker(book.id.value, compact = true) },
            )
            // Only what is under way: an unstarted book draws no bar rather than a zero-width one that reads as data.
            (progress as? EntryProgressUi.InProgress)?.let {
                ProgressBar(
                    value = it.fraction,
                    label = "Listening progress",
                    look = ProgressLook.Overlay,
                    percent = it.percent,
                )
            }
        }

        Div(attrs = { classes("sd-book-text") }) {
            Div(attrs = { classes("sd-book-t") }) { Text(title) }
            Div(attrs = { classes("sd-book-sub") }) { Text(detail) }
        }

        if (progress == EntryProgressUi.Finished) {
            Span(attrs = { classes("sd-done") }) {
                Icon(WebIcon.Check, size = DONE_ICON_SIZE)
                Text("Finished")
            }
        }
    }
}

/** Where the reader is with a whole book, as its row draws it. */
internal fun SeriesDetailUiState.Ready.progressOf(book: BookListItem): EntryProgressUi? =
    if (book.id in finishedBookIds) {
        EntryProgressUi.Finished
    } else {
        bookProgress[book.id]?.let { EntryProgressUi.InProgress(it.percent, it.fraction, it.remainingMs) }
    }

/** This book's position in [seriesId], as a person would write it — `"#1"`, `"#1.5"`, or null. */
private fun sequenceLabel(
    book: BookListItem,
    seriesId: String,
): String? =
    book.series
        .firstOrNull { it.seriesId == seriesId }
        ?.sequenceLabel
        ?.let { "#$it" }

/** "Brandon Sanderson · 45h 12m", dropping the author when the book names none. */
internal fun authorAndLength(book: BookListItem): String {
    val authors = book.authors.joinToString(", ") { it.name }
    return if (authors.isBlank()) book.formatDuration() else "$authors · ${book.formatDuration()}"
}

private const val ROW_COVER_RUNG = 150

private const val ROW_COVER_SIZE = 56

private const val DONE_ICON_SIZE = 15
