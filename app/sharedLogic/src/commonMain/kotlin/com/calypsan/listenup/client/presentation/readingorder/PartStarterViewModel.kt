package com.calypsan.listenup.client.presentation.readingorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Plays a part of a book from wherever a screen names one: Continue on a series page, the part's own sheet, Home's
 * cards. A book has one saved place, so this moves it, and every start can be taken back.
 */
class PartStarterViewModel internal constructor(
    partsOnRecord: PartsOnRecord,
    private val placeJump: PlaceJump,
    private val history: ListeningHistoryRepository,
    errorBus: ErrorBus,
) : ViewModel() {
    private val parts = PartsAtHand(partsOnRecord, viewModelScope, errorBus)

    private val eventChannel = Channel<PartStarterEvent>(Channel.BUFFERED)

    /** What came of [play] and [startOver], once each. */
    val events: Flow<PartStarterEvent> = eventChannel.receiveAsFlow()

    /**
     * Play the part [entryId] from where the listener left it, else from its beginning. With [askFirst], a start that
     * would lose their place in the book does nothing but announce [PartStarterEvent.WouldLosePlace]; the answer is to
     * call this again without it.
     */
    fun play(
        entryId: String,
        askFirst: Boolean,
    ) {
        parts.withPart(entryId) { part ->
            if (!askFirst) {
                start(part, placeJump::playPart)
            } else {
                viewModelScope.launch {
                    val lostMs = placeJump.placeLostBy(part)
                    if (lostMs == null) {
                        start(part, placeJump::playPart)
                    } else {
                        val lost = history.placeIn(part.bookId.value, lostMs)
                        eventChannel.trySend(PartStarterEvent.WouldLosePlace(entryId, part.name, lost))
                    }
                }
            }
        }
    }

    /** Play the part [entryId] from its beginning, wherever the listener left it. */
    fun startOver(entryId: String) {
        parts.withPart(entryId) { start(it, placeJump::startPartOver) }
    }

    private fun start(
        part: PlayingPart,
        begin: (PlayingPart) -> JumpUndo,
    ) {
        val undo = begin(part)
        viewModelScope.launch {
            val left = undo.placeLeft()?.let { history.placeIn(part.bookId.value, it) }
            eventChannel.trySend(PartStarterEvent.Started(part.name, left, undo))
        }
    }
}

/** What came of asking [PartStarterViewModel] to play a part. */
sealed interface PartStarterEvent {
    /**
     * The player was sent to the part [name]. When [left] is there, the listener was somewhere else in the book: show
     * that place and offer [undo], once [JumpUndo.awaitPlaying] has answered true, only if it [JumpUndo.canUndo], and
     * until [JumpUndo.awaitSpent]. All of it works after the screen has closed.
     *
     * @property left the place in the book they left, or null when none was lost.
     */
    data class Started(
        val name: String,
        val left: HistoryPlace?,
        val undo: JumpUndo,
    ) : PartStarterEvent

    /** Nothing has moved yet: playing the part [name] would overwrite [lost], the listener's place in its book. */
    data class WouldLosePlace(
        val entryId: String,
        val name: String,
        val lost: HistoryPlace,
    ) : PartStarterEvent
}
