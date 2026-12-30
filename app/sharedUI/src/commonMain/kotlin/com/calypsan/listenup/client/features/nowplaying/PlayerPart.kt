package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter

/*
 * A part of a book, say one story of a collection, that a reading order plays as an entry of its own. Every surface of
 * the player goes by its name, and the book is where it is from.
 */

/** What a listener can do with a part, while it plays, once it has ended, and after leaving it. */
@Immutable
internal data class PartActions(
    val goToChapter: (index: Int) -> Unit,
    val returnToIt: () -> Unit,
    val playNext: () -> Unit,
    val keepPlayingTheBook: () -> Unit,
    val listenAgain: () -> Unit,
    val markBookFinished: () -> Unit,
    val undoMarkBookFinished: () -> Unit,
)

internal fun PlayingPartViewModel.actions(): PartActions =
    PartActions(
        goToChapter = ::goToChapter,
        returnToIt = ::returnToPart,
        playNext = ::playNext,
        keepPlayingTheBook = ::keepPlayingTheBook,
        listenAgain = ::listenAgain,
        markBookFinished = ::markBookFinished,
        undoMarkBookFinished = ::undoMarkBookFinished,
    )

/** The part that plays, if one does, and what to do with it. */
@Immutable
internal data class PlayerPart(
    val state: PlayingPartUiState,
    val actions: PartActions,
)

/**
 * The [PlayerPart] for every player surface under it: the mini player, Now Playing in each layout, and the reader's
 * pane. Null in a preview, where a book plays as itself.
 */
internal val LocalPlayerPart = compositionLocalOf<PlayerPart?> { null }

@Composable
internal fun rememberPlayerPart(parts: PlayingPartViewModel): PlayerPart {
    val state by parts.uiState.collectAsStateWithLifecycle()
    val actions = remember(parts) { parts.actions() }
    return PlayerPart(state, actions)
}

/** The part of this book that [LocalPlayerPart] knows of. */
@Composable
internal fun PlayerUiState.Loaded.partState(): PlayingPartUiState =
    LocalPlayerPart.current?.run { state.inBook(this@partState) } ?: PlayingPartUiState.WholeBook

/** What the player calls what it plays: the part's name, or the book's title. */
@Composable
internal fun PlayerUiState.Loaded.shownTitle(): String = partState().part?.name ?: book.title

/** Only what belongs to [state]'s book: the two are read one after the other, and may be a book apart for a moment. */
internal fun PlayingPartUiState.inBook(state: PlayerUiState.Loaded): PlayingPartUiState {
    val bookId = part?.bookId ?: left?.bookId
    return if (bookId?.value == state.book.id) this else PlayingPartUiState.WholeBook
}

internal fun PlayingPart.leftMs(progress: PlayerProgress): Long = leftMs(progress.bookPositionMs)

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

/**
 * What becomes of the page that a part ended on: [onLeft] however the player closes, and [onStopped] when the device is
 * switched off or shows something else, with the page still there underneath.
 */
@Composable
internal fun OnEndingOutOfSight(
    isOpen: Flow<Boolean>,
    onLeft: () -> Unit,
    onStopped: () -> Unit,
) {
    val leave by rememberUpdatedState(onLeft)
    LaunchedEffect(isOpen) {
        isOpen
            .dropWhile { !it }
            .filter { !it }
            .collect { leave() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onStopped() }
}
