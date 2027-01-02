package com.calypsan.listenup.web.features.nowplaying

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.features.readingorder.asJumps
import com.calypsan.listenup.web.lifecycle.onTabHiding
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/**
 * The part of its book that the shell's player has, say one story of a collection that a reading order plays as an entry
 * of its own: what it is, how it ended, and what can be done with it.
 */
class PartPlayback(
    val state: StateFlow<PlayingPartUiState>,
    /** Every "Play next" at the end of a part that left another place in the book it went on with, once each. */
    val jumps: Flow<UndoableJump>,
    /** Play a book from a chapter's start, in book ms. One outside the part that plays leaves it, with a way back. */
    val onPlayFrom: (bookId: BookId, startMs: Long) -> Unit,
    /** Go to a chapter of the loaded book, by its place in the book's own list. */
    val onGoToChapter: (Int) -> Unit,
    val actions: PartActions,
    /** The page that says the part is over was left, and its question with it. */
    val onLeaveEnding: () -> Unit,
    override val close: () -> Unit,
) : RouteSession

/** What Now Playing offers for a part, once it has ended and after it was left. */
class PartActions(
    val onReturnToPart: () -> Unit,
    val onPlayNext: () -> Unit,
    val onKeepPlayingTheBook: () -> Unit,
    val onListenAgain: () -> Unit,
    val onMarkBookFinished: () -> Unit,
    val onUndoMarkBookFinished: () -> Unit,
)

/** The production source: the shared [PlayingPartViewModel], for as long as the shell has a player. */
internal fun graphPartPlayback(koin: Koin): PartPlayback {
    val viewModel = koin.get<PlayingPartViewModel>()
    val store = ViewModelStore().apply { put("part", viewModel) }
    // A tab that closes says nothing more: what was marked as finished is saved now, or it is lost.
    val stopWatchingTab = onTabHiding(viewModel::keepMark)
    return PartPlayback(
        state = viewModel.uiState,
        jumps = viewModel.storyStarts.asJumps(),
        onPlayFrom = viewModel::playFrom,
        onGoToChapter = viewModel::goToChapter,
        actions =
            PartActions(
                onReturnToPart = viewModel::returnToPart,
                onPlayNext = viewModel::playNext,
                onKeepPlayingTheBook = viewModel::keepPlayingTheBook,
                onListenAgain = viewModel::listenAgain,
                onMarkBookFinished = viewModel::markBookFinished,
                onUndoMarkBookFinished = viewModel::undoMarkBookFinished,
            ),
        onLeaveEnding = viewModel::leaveEnding,
        close = {
            stopWatchingTab()
            store.clear()
        },
    )
}
