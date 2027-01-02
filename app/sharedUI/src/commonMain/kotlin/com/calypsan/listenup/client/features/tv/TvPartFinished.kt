package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.features.nowplaying.PartActions
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.client.presentation.player.PlayerBook
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_home
import listenup.composeapp.generated.resources.part_book_marked_finished
import listenup.composeapp.generated.resources.part_finished_a11y
import listenup.composeapp.generated.resources.part_heard_every
import listenup.composeapp.generated.resources.part_keep_playing
import listenup.composeapp.generated.resources.part_last_in_order
import listenup.composeapp.generated.resources.part_mark_book_finished
import listenup.composeapp.generated.resources.part_next_a11y
import listenup.composeapp.generated.resources.part_play_next
import listenup.composeapp.generated.resources.part_timer_stopped
import listenup.composeapp.generated.resources.part_undo
import listenup.composeapp.generated.resources.player_mini_listen_again
import listenup.composeapp.generated.resources.tv_place_of_all
import org.jetbrains.compose.resources.stringResource

private val NextCoverBesideLargeText = 170.dp

/** Long words make a wide button, which grows further when it has the focus. */
private val Apart = 24.dp

/**
 * The end of a part of [book] that a reading order played on its own. What comes next is the order's, and the book
 * isn't finished by it, so there are no stars. Nothing goes on by itself: whoever was listening may be asleep.
 *
 * @param isCovered whether a panel is open over it, which has the focus until it closes.
 */
@Composable
internal fun TvPartFinished(
    book: PlayerBook,
    ended: PartEnded,
    actions: TvPlayerActions,
    isCovered: Boolean,
) {
    val finished = book.onTelevision(ended.part)
    val next = ended.next
    val again = PageButton(stringResource(Res.string.player_mini_listen_again), actions.part.listenAgain)
    val home = PageButton(stringResource(Res.string.common_home), actions.home)
    val withTheBook = bookButton(ended.book, actions.part)
    val isLong = finished.name.length > LONG_PLAYER_TITLE
    PlayerPage {
        FinishedBook(
            book = finished,
            cover = if (next == null) playerCover() else FinishedCover,
            titleStyle =
                when {
                    isLong -> TvText.head
                    next == null -> TvText.hero
                    else -> TvText.title
                },
            authors = finished.byline(),
            spoken = ended.spoken(),
        ) {
            BookQuestion(ended.book)
            if (ended.isTimerUp) UnderName(stringResource(Res.string.part_timer_stopped))
        }
        if (next == null) {
            ended.completedOrder?.let { order ->
                Text(
                    stringResource(Res.string.part_last_in_order, order),
                    style = TvText.title,
                    modifier = Modifier.padding(top = 34.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Buttons(listOfNotNull(withTheBook, again, home), apart = Apart, takesFocus = !isCovered)
        } else {
            Spacer(Modifier.weight(1f))
            NextUp(
                book = next.onTelevision(),
                cover = if (isLargeText()) NextCoverBesideLargeText else NextCover,
                follows = next.orderName,
                about =
                    listOfNotNull(
                        next.partName?.let { fromBook(it, next.bookTitle) },
                        stringResource(Res.string.tv_place_of_all, next.number, next.total),
                        shortDuration(next.durationMs),
                    ),
            ) {
                val playNext = PageButton(stringResource(Res.string.part_play_next), actions.part.playNext)
                Buttons(listOfNotNull(playNext, withTheBook, home), apart = Apart, takesFocus = !isCovered)
            }
        }
    }
}

private fun PartEndedNext.onTelevision() =
    TvBook(
        id = bookId,
        title = bookTitle,
        authors = null,
        coverPath = coverPath,
        coverHash = coverHash,
        part = partName,
    )

/** What there is to do with the whole book, always at the same place, so that taking it back needs no other key. */
@Composable
private fun bookButton(
    book: PartEndedBook,
    actions: PartActions,
): PageButton? =
    when (book) {
        PartEndedBook.KeepPlaying -> {
            PageButton(stringResource(Res.string.part_keep_playing), actions.keepPlayingTheBook)
        }

        PartEndedBook.MarkFinished -> {
            PageButton(stringResource(Res.string.part_mark_book_finished), actions.markBookFinished)
        }

        PartEndedBook.MarkedFinished -> {
            PageButton(stringResource(Res.string.part_undo), actions.undoMarkBookFinished)
        }

        PartEndedBook.Over -> {
            null
        }
    }

@Composable
private fun BookQuestion(book: PartEndedBook) {
    when (book) {
        PartEndedBook.MarkFinished -> {
            UnderName(stringResource(Res.string.part_heard_every))
        }

        PartEndedBook.MarkedFinished -> {
            UnderName(
                stringResource(Res.string.part_book_marked_finished),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        PartEndedBook.KeepPlaying, PartEndedBook.Over -> {}
    }
}

@Composable
private fun UnderName(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, style = TvText.body, modifier = modifier.padding(top = 3.dp))
}

/** "You finished The Ferryman's Bell. Next in Saltmarsh: The Heron's Alibi, 4 of 7." */
@Composable
private fun PartEnded.spoken(): String =
    listOfNotNull(
        stringResource(Res.string.part_finished_a11y, part.name),
        // Once it is marked, that is said by itself.
        stringResource(Res.string.part_heard_every).takeIf { book == PartEndedBook.MarkFinished },
        next?.run {
            stringResource(Res.string.part_next_a11y, orderName, partName ?: bookTitle, number, total)
        } ?: completedOrder?.let { stringResource(Res.string.part_last_in_order, it) },
    ).joinToString(" ")
