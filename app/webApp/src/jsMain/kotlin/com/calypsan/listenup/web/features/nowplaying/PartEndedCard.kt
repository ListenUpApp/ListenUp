package com.calypsan.listenup.web.features.nowplaying

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.features.home.HomeWords
import com.calypsan.listenup.web.features.home.finishedDaysAgo
import com.calypsan.listenup.web.features.home.shortDayMonth
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/**
 * The end of a part of [bookTitle], where the finished book's card goes: when it was heard, what the reading order goes
 * on with, and the rest of the book. Nothing starts by itself. Once every part has been heard it asks, below what comes
 * next, whether the whole book is finished; leaving that alone answers nothing.
 */
@Composable
internal fun PartEndedCard(
    ended: PartEnded,
    bookTitle: String,
    actions: PartActions,
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    zone: TimeZone = TimeZoneContext.System.currentTimeZone(),
) {
    val next = ended.next
    Div(attrs = { classes("np-card", "finished", "np-part-end") }) {
        P(attrs = { classes("np-card-t") }) { Text(heardLine(ended, nowMs, zone)) }
        heardDays(ended, zone)?.let { days -> P(attrs = { classes("np-card-c") }) { Text(days) } }
        if (ended.isTimerUp) P(attrs = { classes("np-card-c") }) { Text(PlayingPartWords.TIMER_STOPPED) }
        if (next != null) {
            NextEntry(next)
        } else {
            ended.completedOrder?.let { order ->
                P(attrs = { classes("np-card-c") }) { Text(PlayingPartWords.lastInOrder(order)) }
            }
        }
        Div(attrs = { classes("np-card-actions") }) {
            if (next != null) {
                LeavingButton(PlayingPartWords.PLAY_NEXT, ButtonKind.Primary, actions.onPlayNext)
            } else {
                LeavingButton(PlayingPartWords.LISTEN_AGAIN, ButtonKind.Primary, actions.onListenAgain)
            }
            if (ended.book == PartEndedBook.KeepPlaying) {
                LeavingButton(
                    PlayingPartWords.keepPlaying(ended.part.name, bookTitle),
                    ButtonKind.Secondary,
                    actions.onKeepPlayingTheBook,
                )
            }
        }
        WholeBookQuestion(ended.book, bookTitle, actions)
    }
}

/** "Finished today · 6h 17m", or the length alone when it isn't known when it was heard. */
private fun heardLine(
    ended: PartEnded,
    nowMs: Long,
    zone: TimeZone,
): String =
    listOfNotNull(
        ended.listened?.let { HomeWords.finished(finishedDaysAgo(it.finishedAtMs, nowMs, zone)) },
        DurationFormatter.hoursMinutes(ended.part.lengthMs.milliseconds),
    ).joinToString(" · ")

/** "8 Dec – 14 Dec", for a part that took more than a day. */
private fun heardDays(
    ended: PartEnded,
    zone: TimeZone,
): String? {
    val listened = ended.listened ?: return null
    val began = shortDayMonth(listened.startedAtMs, zone)
    val finished = shortDayMonth(listened.finishedAtMs, zone)
    return "$began – $finished".takeIf { began != finished }
}

/** The order's next entry: "Next in Winter, in order", over the book or the part, where it is from and its place. */
@Composable
private fun NextEntry(next: PartEndedNext) {
    NextUpRow(
        coverTitle = next.bookTitle,
        bookId = next.bookId,
        coverHash = next.coverHash,
        label = HomeWords.nextInOrder(next.orderName),
        title = next.partName ?: next.bookTitle,
        place =
            listOfNotNull(
                next.partName?.let { HomeWords.from(it, next.bookTitle) },
                "${next.number} of ${next.total}",
            ).joinToString(" · "),
    )
}

/** A button that takes the card away with it: focus goes on to what plays, not to the top of the page. */
@Composable
private fun LeavingButton(
    label: String,
    kind: ButtonKind,
    onClick: () -> Unit,
) {
    Button(kind = kind, size = ButtonSize.Lg, onClick = {
        onClick()
        focusWhatPlays()
    }) { Text(label) }
}

/** Whether the whole book is finished, and once it is, the way to take that back: the same button, which keeps focus. */
@Composable
private fun WholeBookQuestion(
    book: PartEndedBook,
    bookTitle: String,
    actions: PartActions,
) {
    val isMarked = book == PartEndedBook.MarkedFinished
    if (!isMarked && book != PartEndedBook.MarkFinished) return
    Div(attrs = { classes("np-book-q") }) {
        P(attrs = {
            classes("np-book-q-t")
            attr("role", "status")
        }) {
            if (isMarked) Icon(WebIcon.Check, size = CHECK_SIZE)
            Span {
                Text(
                    if (isMarked) {
                        PlayingPartWords.bookMarkedFinished(bookTitle)
                    } else {
                        PlayingPartWords.heardEvery(bookTitle)
                    },
                )
            }
        }
        Button(
            kind = if (isMarked) ButtonKind.Ghost else ButtonKind.Secondary,
            size = ButtonSize.Lg,
            onClick = if (isMarked) actions.onUndoMarkBookFinished else actions.onMarkBookFinished,
        ) { Text(if (isMarked) PlayingPartWords.UNDO else PlayingPartWords.MARK_BOOK_FINISHED) }
    }
}

private const val CHECK_SIZE = 18
