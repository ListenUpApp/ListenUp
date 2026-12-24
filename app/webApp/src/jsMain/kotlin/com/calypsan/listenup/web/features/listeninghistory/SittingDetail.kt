package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.TimelinePoint
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LinkButton
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.attributes.AttrsScope
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Ol
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLHeadingElement
import org.jetbrains.compose.web.dom.Button as DomButton

/** What an open sitting offers. */
internal class DetailActions(
    val onPlayFrom: (HistoryPlace) -> Unit,
    /** Opens everything heard of this sitting's book, or null on the page that already is that. */
    val onOpenBookHistory: ((bookId: String) -> Unit)?,
    val onClose: () -> Unit,
)

/** An open sitting beside the list, as far down the page as the reader is. */
@Composable
internal fun SittingColumn(
    detail: HistoryDetail,
    date: String,
    clock: HistoryClock,
    actions: DetailActions,
    onHeading: (HTMLElement?) -> Unit,
) {
    Section(attrs = {
        id(DETAIL_COLUMN_ID)
        classes("hl-side")
        attr("aria-label", HistoryWords.SITTING_DETAILS)
        onKeyDown { event ->
            if (event.key == "Escape") {
                event.preventDefault()
                actions.onClose()
            }
        }
    }) {
        SittingDetail(detail, date, clock, actions) {
            ref { element ->
                onHeading(element)
                onDispose { onHeading(null) }
            }
        }
    }
}

/** An open sitting over the list, on a screen without room for both. */
@Composable
internal fun SittingSheet(
    detail: HistoryDetail,
    date: String,
    clock: HistoryClock,
    actions: DetailActions,
) {
    ModalDialog(
        open = true,
        title = HistoryWords.title(detail.sitting.book),
        onDismiss = actions.onClose,
        panelClass = "hl-sheet",
        extraClass = "panel-sheet",
        // The sitting's own heading, beside its cover, says it.
        showTitle = false,
        dismissOnOutsidePress = true,
    ) {
        DomButton(attrs = {
            classes("hl-grab")
            attr("type", "button")
            attr("aria-label", "Close")
            onClick { actions.onClose() }
        })
        // Without it the dialog would start on its first control, the handle, before anyone knows what opened.
        SittingDetail(detail, date, clock, actions) { attr("autofocus", "") }
    }
}

/** The book, when and how it was heard, the places to go back to, and the ways to play from them. */
@Composable
private fun SittingDetail(
    detail: HistoryDetail,
    date: String,
    clock: HistoryClock,
    actions: DetailActions,
    headingAttrs: AttrsScope<HTMLHeadingElement>.() -> Unit,
) {
    val sitting = detail.sitting
    val book = sitting.book as? HistoryBook.InLibrary
    val onPlayFrom = actions.onPlayFrom.takeIf { book != null && !book.isHeld }
    Div(attrs = { classes("hl-detail") }) {
        Div(attrs = { classes("hl-book") }) {
            HistoryCover(sitting.book, COVER_PX, COVER_RADIUS)
            Div(attrs = { classes("hl-book-w") }) {
                H2(attrs = {
                    attr("tabindex", "-1")
                    headingAttrs()
                }) { Text(HistoryWords.title(sitting.book)) }
                book?.authorName?.let { P { Text(it) } }
            }
        }
        Summary(sitting, date, clock)
        Timeline(detail.timeline, clock, onPlayFrom)
        Div(attrs = { classes("hl-actions") }) {
            if (book?.isHeld == true) P(attrs = { classes("hl-note") }) { Text(HistoryWords.HELD) }
            onPlayFrom?.let { play ->
                Button(kind = ButtonKind.Primary, size = ButtonSize.Lg, fill = true, onClick = { play(sitting.to) }) {
                    Icon(WebIcon.Play, size = PLAY_PX)
                    Text(HistoryWords.PLAY_WHERE_STOPPED)
                }
                Button(kind = ButtonKind.Secondary, fill = true, onClick = { play(sitting.from) }) {
                    Text(HistoryWords.PLAY_WHERE_STARTED)
                }
            }
            actions.onOpenBookHistory?.let { open ->
                LinkButton(HistoryWords.ALL_FOR_THIS_BOOK) { open(sitting.book.bookId) }
            }
        }
    }
}

@Composable
private fun Summary(
    sitting: HistorySitting,
    date: String,
    clock: HistoryClock,
) {
    Div(attrs = { classes("hl-sum") }) {
        P(attrs = { classes("hl-sum-main") }) {
            DottedFacts(
                listOfNotNull(
                    clock.shortDay(date),
                    clock.range(sitting.startedAtMs, sitting.endedAtMs),
                    HistoryWords.listened(sitting.listenedMs),
                    sitting.speed?.let(HistoryWords::speed),
                ),
            )
        }
        HistoryWords.source(sitting)?.let { P { Text(it) } }
    }
}

/** Where the sitting began, paused, skipped and stopped, in order, each with its play button when the book can play. */
@Composable
private fun Timeline(
    points: List<TimelinePoint>,
    clock: HistoryClock,
    onPlayFrom: ((HistoryPlace) -> Unit)?,
) {
    Ol(attrs = {
        classes("hl-tl")
        attr("aria-label", HistoryWords.PLACES)
    }) {
        points.forEachIndexed { index, point ->
            key(index) {
                Li(attrs = { if (point is TimelinePoint.Started || point is TimelinePoint.Stopped) classes("end") }) {
                    Span(attrs = { classes("hl-tl-w") }) {
                        Span(attrs = { classes("hl-tl-k") }) { Text(HistoryWords.point(point)) }
                        Span(attrs = { classes("hl-pos") }) {
                            DottedFacts(listOfNotNull(HistoryWords.pointPlace(point), point.atMs?.let(clock::time)))
                        }
                    }
                    onPlayFrom?.let { play ->
                        Button(
                            kind = ButtonKind.Icon,
                            label = SpokenHistory.playFrom(point.place),
                            onClick = { play(point.place) },
                        ) { Icon(WebIcon.Play, size = PLAY_PX) }
                    }
                }
            }
        }
    }
}

/** What an open row's `aria-controls` names. */
internal const val DETAIL_COLUMN_ID = "sitting-details"

private const val COVER_PX = 72
private const val COVER_RADIUS = 12
private const val PLAY_PX = 16
