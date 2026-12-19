@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.core.SeriesId
import kotlinx.coroutines.flow.Flow

/** Reading orders (#962): the user-made orders in the library, and which order the reader follows on each series. */
internal interface ReadingOrderRepository {
    /** Every live order and the reader's choices. Emits again only when one of them changes. */
    fun observeReadingOrders(): Flow<ReadingOrders>

    /**
     * Makes [choice] the reader's order on [seriesId], or with null clears it, so the series inherits from the
     * one above it. Offline-first: it takes effect at once and syncs when there is a connection.
     */
    suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit>
}
