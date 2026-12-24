package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/** One sitting in its day: the book, how long, when and how, and from where to where. */
@Composable
internal fun SittingRow(
    sitting: HistorySitting,
    rows: RowContext,
) {
    val time = rows.clock.range(sitting.startedAtMs, sitting.endedAtMs)
    if (sitting.book is HistoryBook.Removed) {
        RemovedRow(sitting, time)
        return
    }
    OpeningRow(sitting.key, SpokenHistory.openSitting(sitting, time), rows) {
        if (!rows.isOneBook) HistoryCover(sitting.book, ROW_COVER_PX, ROW_COVER_RADIUS)
        Span(attrs = { classes("hl-words") }) {
            if (rows.isOneBook) {
                RowHead(time, sitting)
                Places(sitting)
                Facts(HistoryWords.circumstances(sitting))
            } else {
                RowHead(HistoryWords.title(sitting.book), sitting)
                Facts([time] + HistoryWords.circumstances(sitting))
                Places(sitting)
            }
        }
    }
}

/** A day's plays of under a minute: "3 brief plays", which opens to a short line for each. */
@Composable
internal fun BriefPlays(
    day: HistoryDay,
    rows: RowContext,
    isOpen: Boolean,
    onToggle: () -> Unit,
) {
    val listId = "brief-${day.date}"
    Button(attrs = {
        classes("hl-brief")
        if (rows.isOneBook) classes("is-one-book")
        attr("type", "button")
        attr("aria-expanded", isOpen.toString())
        if (isOpen) attr("aria-controls", listId)
        onClick { onToggle() }
    }) {
        Span { Text(HistoryWords.briefPlays(day.brief.size)) }
        Icon(WebIcon.ChevronDown, size = CHEVRON_PX)
    }
    if (isOpen) {
        Div(attrs = {
            id(listId)
            classes("hl-briefs")
        }) {
            day.brief.forEach { sitting -> key(sitting.key) { BriefRow(sitting, rows) } }
        }
    }
}

@Composable
private fun BriefRow(
    sitting: HistorySitting,
    rows: RowContext,
) {
    val time = rows.clock.time(sitting.startedAtMs)
    val content: @Composable () -> Unit = {
        if (!rows.isOneBook) {
            Span(attrs = { classes("hl-pad") }) { HistoryCover(sitting.book, BRIEF_COVER_PX, BRIEF_COVER_RADIUS) }
            Span(attrs = { classes("hl-brief-t") }) { Text(HistoryWords.title(sitting.book)) }
        }
        Span(attrs = { classes("hl-pos") }) { Text("$time · ${HistoryWords.length(sitting.listenedMs)}") }
    }
    if (sitting.book is HistoryBook.Removed) {
        Div(attrs = { classes("hl-row", "hl-small", "is-static") }) { content() }
    } else {
        OpeningRow(sitting.key, SpokenHistory.openBrief(sitting, time), rows, isSmall = true, content)
    }
}

/**
 * A row that opens its sitting. Beside the list it works like a disclosure, so the open row says so and pressing it
 * again closes it; under a sheet it opens a dialog.
 */
@Composable
private fun OpeningRow(
    key: String,
    label: String,
    rows: RowContext,
    isSmall: Boolean = false,
    content: @Composable () -> Unit,
) {
    val isOpen = rows.hasColumn && rows.openKey == key
    Button(attrs = {
        classes("hl-row")
        if (isSmall) classes("hl-small")
        if (isOpen) classes("on")
        attr("type", "button")
        attr("aria-label", label)
        if (rows.hasColumn) {
            attr("aria-expanded", isOpen.toString())
            if (isOpen) attr("aria-controls", DETAIL_COLUMN_ID)
        } else {
            attr("aria-haspopup", "dialog")
        }
        onClick { event -> (event.currentTarget as? HTMLElement)?.let { rows.onPress(key, it) } }
    }) { content() }
}

/** A sitting with a book that has gone. There is nothing left to open or play, so it is not a button. */
@Composable
private fun RemovedRow(
    sitting: HistorySitting,
    time: String,
) {
    Div(attrs = { classes("hl-row", "is-static") }) {
        HistoryCover(sitting.book, ROW_COVER_PX, ROW_COVER_RADIUS)
        Span(attrs = { classes("hl-words") }) {
            RowHead(HistoryWords.title(sitting.book), sitting)
            Facts([time])
        }
    }
}

@Composable
private fun RowHead(
    title: String,
    sitting: HistorySitting,
) {
    Span(attrs = { classes("hl-head") }) {
        Span(attrs = { classes("hl-t") }) { Text(title) }
        Span(attrs = { classes("hl-dur") }) { Text(HistoryWords.length(sitting.listenedMs)) }
    }
}

/** "Ch 12 · 4:02 → Ch 14 · 0:31", breaking only after the arrow. */
@Composable
private fun Places(sitting: HistorySitting) {
    Span(attrs = { classes("hl-pos") }) {
        Span(attrs = { classes("hl-nb") }) { Text("${HistoryWords.place(sitting.from)} →") }
        Text(" ")
        Span(attrs = { classes("hl-nb") }) { Text(HistoryWords.place(sitting.to)) }
    }
}

@Composable
private fun Facts(facts: List<String>) {
    if (facts.isEmpty()) return
    Span(attrs = { classes("hl-l") }) { DottedFacts(facts) }
}

/** [facts] with a dot between them, each kept on one line where it fits. */
@Composable
internal fun DottedFacts(facts: List<String>) {
    facts.forEachIndexed { index, fact ->
        key(index) {
            if (index > 0) Text(" · ")
            Span(attrs = { classes("hl-nb") }) { Text(fact) }
        }
    }
}

/** A book's cover, or the empty tile of one that has gone. Always beside the book's name, so silent. */
@Composable
internal fun HistoryCover(
    book: HistoryBook,
    size: Int,
    radius: Int,
) {
    when (book) {
        is HistoryBook.InLibrary -> {
            Cover(
                title = book.title,
                // Twice the box, for a dense screen.
                imageUrl = coverUrl(book.bookId, book.coverHash, width = size * 2),
                size = size,
                radius = radius,
                decorative = true,
                overlay = { RestrictedMarker(book.bookId, compact = true) },
            )
        }

        is HistoryBook.Removed -> {
            Span(attrs = {
                classes("hl-gone")
                attr("aria-hidden", "true")
                style {
                    property("width", "${size}px")
                    property("height", "${size}px")
                    property("border-radius", "${radius}px")
                }
            }) { Icon(WebIcon.Book, size = size * 2 / 5) }
        }
    }
}

private const val ROW_COVER_PX = 56
private const val ROW_COVER_RADIUS = 10
private const val BRIEF_COVER_PX = 34
private const val BRIEF_COVER_RADIUS = 7
private const val CHEVRON_PX = 16
