package com.calypsan.listenup.client.features.tv

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_from
import listenup.composeapp.generated.resources.part_of_the_book
import org.jetbrains.compose.resources.stringResource

/*
 * A part of a book, say one story of a collection, that a reading order plays as an entry of its own. It goes by its
 * own name on a television, and the book is where it is from.
 */

/** Longer names than this don't fit into a sentence of the player's: it says "the part" instead. */
internal const val LONG_PART_NAME = 40

/** What it goes by: the part's name, or the book's title where it is the book itself. */
internal val TvBook.name: String get() = part ?: title

/** Under the name: where a part is from, or else who wrote the book. */
@Composable
internal fun TvBook.byline(): String? = if (part == null) authors else fromBook(part, title)

/** "from Low Water and Other Stories", which would say nothing under a part called the same as its book. */
@Composable
internal fun fromBook(
    part: String,
    book: String,
): String =
    if (part == book) stringResource(Res.string.part_of_the_book) else stringResource(Res.string.part_from, book)

/** Only what belongs to [state]'s book: the two are read one after the other, and may be a book apart for a moment. */
internal fun PlayingPartUiState.inBook(state: PlayerUiState.Loaded): PlayingPartUiState {
    val bookId = part?.bookId ?: left?.bookId
    return if (bookId?.value == state.book.id) this else PlayingPartUiState.WholeBook
}

internal fun PlayingPart.leftMs(progress: PlayerProgress): Long = leftMs(progress.bookPositionMs)

/** Whether the chapter [state] is in is the last one of this part. */
internal fun PlayingPart.isInLastChapter(state: PlayerUiState.Loaded): Boolean =
    !state.chapter.isWholeBook && state.chapter.startMs + state.chapter.durationMs >= endMs

/**
 * How a list of the whole book's chapters shows the one part that plays.
 *
 * @property first the place in the list of the part's first chapter.
 * @property last the place of its last one.
 */
internal data class PartInList(
    val part: PlayingPart,
    val first: Int,
    val last: Int,
) {
    fun holds(index: Int): Boolean = index in first..last
}

/** Where [part] is among these chapters, or null when none of them begins in it. */
internal fun List<PlayerChapterRow>.placeOf(part: PlayingPart?): PartInList? {
    if (part == null) return null
    val first = indexOfFirst { part.holds(it.startMs) }
    return if (first < 0) null else PartInList(part, first, last = indexOfLast { part.holds(it.startMs) })
}

private val LineWidth = 3.dp
private val LineOffset = 10.dp

/** The line beside a part's chapters. It runs on from one row to the next. */
internal fun Modifier.besideLine(color: Color): Modifier =
    drawBehind {
        drawRect(
            color = color,
            topLeft = Offset(-(LineOffset + LineWidth).toPx(), 0f),
            size = Size(LineWidth.toPx(), size.height),
        )
    }
