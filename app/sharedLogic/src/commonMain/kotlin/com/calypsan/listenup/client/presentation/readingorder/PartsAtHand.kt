package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Every part there is, at hand before one is asked for: a browser only lets a page start sound inside the tap, so
 * there is no time to look it up.
 */
internal class PartsAtHand(
    private val partsOnRecord: PartsOnRecord,
    private val scope: CoroutineScope,
    private val errorBus: ErrorBus,
) {
    private val parts: StateFlow<Map<ReadingOrderEntryId, PlayingPart>?> =
        partsOnRecord.observeAll().stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Do [action] with the part [entryId]. A part that is in no order any more, or whose book is out of reach, can't be
     * played, and that is said instead.
     */
    fun withPart(
        entryId: String,
        action: (PlayingPart) -> Unit,
    ) {
        val id = ReadingOrderEntryId(entryId)
        val known = parts.value
        if (known == null) {
            scope.launch { partsOnRecord.find(id).orSaySo(id, action) }
        } else {
            known[id].orSaySo(id, action)
        }
    }

    private fun PlayingPart?.orSaySo(
        id: ReadingOrderEntryId,
        action: (PlayingPart) -> Unit,
    ) {
        if (this == null) {
            errorBus.emit(PlaybackError.CouldNotStart(debugInfo = "No part on record for entry ${id.value}"))
        } else {
            action(this)
        }
    }
}
