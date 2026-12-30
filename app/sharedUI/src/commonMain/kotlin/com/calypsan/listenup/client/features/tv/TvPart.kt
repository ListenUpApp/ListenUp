package com.calypsan.listenup.client.features.tv

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PlayerUiState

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

/** Whether the chapter [state] is in is the last one of this part. */
internal fun PlayingPart.isInLastChapter(state: PlayerUiState.Loaded): Boolean =
    !state.chapter.isWholeBook && state.chapter.startMs + state.chapter.durationMs >= endMs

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
