package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Starts the parts a view model names, for as long as its [scope] lives. A book has one saved place, so a start moves
 * it: each one says which place it left and can be taken back, or asks first.
 */
internal class PartStarter(
    private val partsOnRecord: PartsOnRecord,
    private val placeJump: PlaceJump,
    private val history: ListeningHistoryRepository,
    private val errorBus: ErrorBus,
    private val scope: CoroutineScope,
) {
    /**
     * Every part there is, at hand before one is asked for: a browser only lets a page start sound inside the tap, so
     * there is no time to look it up.
     */
    private val parts: StateFlow<Map<ReadingOrderEntryId, PlayingPart>?> =
        partsOnRecord.observeAll().stateIn(scope, SharingStarted.Eagerly, null)

    private val eventChannel = Channel<PartStarterEvent>(Channel.BUFFERED)

    /** What came of [play] and [startOver], once each. */
    val events: Flow<PartStarterEvent> = eventChannel.receiveAsFlow()

    /** [PartStarterViewModel.play]. */
    fun play(
        entryId: ReadingOrderEntryId,
        askFirst: Boolean,
    ) {
        withPart(entryId) { part ->
            if (!askFirst) {
                start(part, placeJump::playPart)
            } else {
                scope.launch {
                    val lostMs = placeJump.placeLostBy(part)
                    if (lostMs == null) {
                        start(part, placeJump::playPart)
                    } else {
                        val lost = history.placeIn(part.bookId.value, lostMs)
                        eventChannel.trySend(PartStarterEvent.WouldLosePlace(entryId.value, part.name, lost))
                    }
                }
            }
        }
    }

    /** [PartStarterViewModel.startOver]. */
    fun startOver(entryId: ReadingOrderEntryId) {
        withPart(entryId) { start(it, placeJump::startPartOver) }
    }

    /** A part that is in no order any more, or whose book is out of reach, can't be played, and that is said instead. */
    private fun withPart(
        entryId: ReadingOrderEntryId,
        action: (PlayingPart) -> Unit,
    ) {
        val known = parts.value
        if (known == null) {
            scope.launch { partsOnRecord.find(entryId).orSaySo(entryId, action) }
        } else {
            known[entryId].orSaySo(entryId, action)
        }
    }

    private fun PlayingPart?.orSaySo(
        entryId: ReadingOrderEntryId,
        action: (PlayingPart) -> Unit,
    ) {
        if (this == null) {
            errorBus.emit(PlaybackError.CouldNotStart(debugInfo = "No part on record for entry ${entryId.value}"))
        } else {
            action(this)
        }
    }

    private fun start(
        part: PlayingPart,
        begin: (PlayingPart) -> JumpUndo,
    ) {
        val undo = begin(part)
        scope.launch {
            val left = undo.placeLeft()?.let { history.placeIn(part.bookId.value, it) }
            eventChannel.trySend(PartStarterEvent.Started(part.name, left, undo))
        }
    }
}
